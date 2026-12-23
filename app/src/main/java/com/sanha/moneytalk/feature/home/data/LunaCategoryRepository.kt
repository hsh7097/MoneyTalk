package com.sanha.moneytalk.feature.home.data

import android.content.Context
import android.os.SystemClock
import com.google.firebase.appcheck.FirebaseAppCheck
import com.sanha.moneytalk.core.firebase.FirebaseAiRequestCircuit
import com.sanha.moneytalk.core.firebase.GeminiConfigProvider
import com.sanha.moneytalk.core.firebase.PlayAiConsent
import com.sanha.moneytalk.core.model.Category
import com.sanha.moneytalk.core.model.CategoryProvider
import com.sanha.moneytalk.core.model.CategoryType
import com.sanha.moneytalk.core.util.MoneyTalkLogger
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

/** 개인 설치는 등록 기기 전용 서버, 동의한 Play 설치는 App Check 검증 서버를 사용한다. */
@Singleton
class LunaCategoryRepository @Inject constructor(
    @ApplicationContext private val context: Context,
    private val config: GeminiConfigProvider,
    private val categories: CategoryProvider
) : GeminiCategoryRepository {
    override val mappingSource = "luna"
    private val signer = PersonalDeviceSigner(context)
    private val circuit = FirebaseAiRequestCircuit()
    private val embeddingCircuit = FirebaseAiRequestCircuit()
    private var classificationReadyUntil = 0L
    private var embeddingReadyUntil = 0L
    private val mutex = Mutex()
    private val client by lazy {
        OkHttpClient.Builder()
            .followRedirects(false)
            .retryOnConnectionFailure(false)
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(62, TimeUnit.SECONDS)
            .callTimeout(65, TimeUnit.SECONDS)
            .build()
    }

    fun prepareDevice() {
        try {
            signer.prepare()
        } catch (e: Exception) {
            circuit.blockFor(COOLDOWN)
            embeddingCircuit.blockFor(COOLDOWN)
            MoneyTalkLogger.w("개인 분류 기기 등록 준비 실패: ${e.javaClass.simpleName}")
        }
    }

    override suspend fun hasApiKey(): Boolean = withContext(Dispatchers.IO) {
        if (!canAttemptClassification()) return@withContext false
        mutex.withLock {
            if (circuit.isBlocked()) return@withLock false
            try {
                ensureActive()
                checkReady(embedding = false)
                true
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                if (!circuit.isBlocked()) circuit.blockFor(RETRY_DELAY)
                false
            }
        }
    }

    override suspend fun canAttemptClassification() =
        PlayAiConsent.useOpenAi(context) && !circuit.isBlocked() && config.isAvailableForSync()

    override suspend fun classifyStoreNames(storeNames: List<String>): Map<String, String> =
        classify(LunaCategoryBatch.create(false, storeNames.associateWith { it }, categories.getExpenseDisplayNames()))

    override suspend fun classifySingleStore(storeName: String): String? =
        classifyStoreNames(listOf(storeName))[storeName]

    override suspend fun prepareReceiptClassifier() =
        prepareReceipt(::canAttemptClassification, config::stillAvailableForReceipt) { name, approved ->
            val batch = LunaCategoryBatch.create(false, mapOf(name to name), ReceiptCategoryPolicy.labels)
            classifyReady(batch, approved)[name]
        }

    override suspend fun classifyIncomeSources(incomeDescriptions: Map<String, String>): Map<String, String> =
        classify(LunaCategoryBatch.create(true, incomeDescriptions, categories.getIncomeDisplayNames()))

    /** 반복 결제는 기기에서 판정하고, 업종만 기존 분류 경로로 묻는다. 사용자 카테고리는 보내지 않는다. */
    internal suspend fun reviewRecurringStores(
        names: List<String>,
        approved: suspend () -> Boolean
    ): Map<String, String> {
        val labels = Category.entries.filter { it.categoryType == CategoryType.EXPENSE }.map { it.displayName }
        val safe = names.filter { it.none(Char::isDigit) && LunaCategoryBatch.canSend(it) }
        return classify(LunaCategoryBatch.create(false, safe.associateWith { it }, labels), approved)
    }

    private suspend fun classify(
        batches: List<LunaCategoryBatch>,
        approved: suspend () -> Boolean = { true }
    ): Map<String, String> {
        if (batches.isEmpty() || !canAttemptClassification()) return emptyMap()
        return classifyReady(batches, approved)
    }

    private suspend fun classifyReady(
        batches: List<LunaCategoryBatch>,
        approved: suspend () -> Boolean
    ): Map<String, String> =
        withContext(Dispatchers.IO) {
            if (batches.isEmpty()) return@withContext emptyMap()
            mutex.withLock {
                if (circuit.isBlocked()) return@withLock emptyMap()
                val results = mutableMapOf<String, String>()
                try {
                    // 기기 등록과 서버 키 설정을 확인하기 전에는 거래처 정보를 보내지 않는다.
                    ensureActive()
                    checkReady(embedding = false)
                    for (batch in batches) {
                        ensureActive()
                        if (!approved()) break
                        val response = request(batch.encode(), approved = approved)
                        if (response.isEmpty()) break
                        ensureActive()
                        results.putAll(batch.parse(response))
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    // 결과를 모르는 요청은 즉시 재전송하지 않는다. 성공한 앞 배치만 보존한다.
                    classificationReadyUntil = 0L
                    if (!circuit.isBlocked()) circuit.blockFor(RETRY_DELAY)
                    MoneyTalkLogger.w("AI 분류 일시 중지: ${e.javaClass.simpleName}")
                }
                results
            }
        }

    internal suspend fun fetchStoreVectors(names: List<String>): List<FloatArray> =
        withContext(Dispatchers.IO) {
            if (!PlayAiConsent.useOpenAi(context) || embeddingCircuit.isBlocked()) return@withContext emptyList()
            val body = StoreEmbeddingPayload.encode(names) ?: return@withContext emptyList()
            mutex.withLock {
                if (embeddingCircuit.isBlocked() || !config.isAvailableForSync()) return@withLock emptyList()
                try {
                    ensureActive()
                    checkReady(embedding = true)
                    ensureActive()
                    val result = request(body, embedding = true)
                    ensureActive()
                    StoreEmbeddingPayload.decode(result, names.size)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    embeddingReadyUntil = 0L
                    if (!embeddingCircuit.isBlocked()) embeddingCircuit.blockFor(RETRY_DELAY)
                    MoneyTalkLogger.w("거래처 임베딩 일시 중지: ${e.javaClass.simpleName}")
                    emptyList()
                }
            }
        }

    /** 기기 등록·키 연결을 확인한 경로에서만 요청한다. 두 경로 모두 mutex 안에서 호출한다. */
    private suspend fun checkReady(embedding: Boolean) {
        val until = if (embedding) embeddingReadyUntil else classificationReadyUntil
        if (SystemClock.elapsedRealtime() < until) return
        request(null, embedding)
        val nextCheck = SystemClock.elapsedRealtime() + READY_TTL
        if (embedding) embeddingReadyUntil = nextCheck else classificationReadyUntil = nextCheck
    }

    private suspend fun request(
        body: ByteArray?,
        embedding: Boolean = false,
        approved: suspend () -> Boolean = { true }
    ): String {
        val requestCircuit = if (embedding) embeddingCircuit else circuit
        check(PlayAiConsent.useOpenAi(context))
        val endpoint = if (PlayAiConsent.isRelease) PLAY_ENDPOINT else ENDPOINT
        val builder = Request.Builder().url(if (embedding) "$endpoint/embed" else endpoint)
        if (PlayAiConsent.isRelease) {
            val token = withTimeoutOrNull(12_000L) {
                FirebaseAppCheck.getInstance().getAppCheckToken(false).await().token
            }
            check(!token.isNullOrBlank())
            builder.header("X-Firebase-AppCheck", token)
        }
        signer.headers(body ?: byteArrayOf()).forEach { (name, value) -> builder.header(name, value) }
        if (body != null) builder.post(body.toRequestBody("application/json".toMediaType()))
        // 토큰을 기다리는 동안 또는 앞선 배치 이후 철회했으면 새 요청을 보내지 않는다.
        kotlinx.coroutines.currentCoroutineContext().ensureActive()
        check(PlayAiConsent.useOpenAi(context))
        if (!approved()) return ""
        client.newCall(builder.build()).execute().use { response ->
            val expectedCode = if (body == null) 204 else 200
            if (response.code != expectedCode) {
                requestCircuit.blockFor(if (response.code in setOf(401, 402, 403, 404, 503)) COOLDOWN else RETRY_DELAY)
                val feature = if (embedding) "가게명 임베딩" else "AI 분류"
                MoneyTalkLogger.w("$feature 서버 응답 코드: ${response.code}")
                error("Classification unavailable")
            }
            return if (body == null) "" else checkNotNull(response.body).string()
        }
    }

    private companion object {
        const val READY_TTL = 60_000L
        const val RETRY_DELAY = 60_000L
        const val COOLDOWN = 15 * 60 * 1000L
        const val ENDPOINT = "https://asia-northeast3-moneytalk-258e5.cloudfunctions.net/classifyMoneyTalk"
        const val PLAY_ENDPOINT = "${ENDPOINT}Play"
    }
}


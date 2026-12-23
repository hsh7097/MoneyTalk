package com.sanha.moneytalk.feature.home.data

import com.sanha.moneytalk.core.util.MoneyTalkLogger

import android.content.Context
import android.os.SystemClock
import com.google.firebase.ai.GenerativeModel
import com.google.firebase.ai.type.generationConfig
import com.sanha.moneytalk.R
import com.sanha.moneytalk.core.firebase.FirebaseAiModelFactory
import com.sanha.moneytalk.core.firebase.FirebaseAiRateLimitPolicy
import com.sanha.moneytalk.core.firebase.FirebaseAiRequestCircuit
import com.sanha.moneytalk.core.firebase.GeminiConfigProvider
import com.sanha.moneytalk.core.firebase.GeminiModelConfig
import com.sanha.moneytalk.core.model.CategoryProvider
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.min
import kotlin.random.Random

/**
 * Gemini API를 사용한 카테고리 분류 Repository 구현체
 *
 * 모델명은 Firebase RTDB에서 원격 관리됩니다 (GeminiModelConfig).
 *
 * @see GeminiCategoryRepository
 */
@Singleton
class GeminiCategoryRepositoryImpl @Inject constructor(
    @ApplicationContext private val context: Context,
    private val categoryReferenceProvider: com.sanha.moneytalk.core.util.CategoryReferenceProvider,
    private val configProvider: GeminiConfigProvider,
    private val firebaseAiModelFactory: FirebaseAiModelFactory,
    private val categoryProvider: CategoryProvider
) : GeminiCategoryRepository {
    companion object {
        private const val CATEGORY_BATCH_SIZE = 13
        private const val INCOME_BATCH_SIZE = 50
        private const val MAX_RETRIES = 3
        /** 첫 인증 실패가 대기 batch의 추가 호출을 막도록 카테고리 LLM 요청을 직렬화한다. */
        private const val LLM_CONCURRENCY = 1
        private const val RETRY_BASE_DELAY_MS = 1000L  // 재시도 기본 딜레이 (1초)
        private const val MAX_RETRY_DELAY_MS = 65000L
        /** 무료 티어 분당 15회 한도와 홈/채팅 호출 여유를 고려한 시작 간격 */
        private const val MIN_REQUEST_INTERVAL_MS = 4200L
        private const val APP_CHECK_FAILURE_COOLDOWN_MS = 15 * 60 * 1000L
    }

    private var generativeModel: GenerativeModel? = null
    private var cachedModelConfig: GeminiModelConfig? = null
    private val llmSemaphore = Semaphore(LLM_CONCURRENCY)
    private val requestThrottleMutex = Mutex()
    private var nextRequestAtElapsedRealtime = 0L
    private val appCheckCircuit = FirebaseAiRequestCircuit()

    override suspend fun hasApiKey(): Boolean {
        return configProvider.isServiceAvailable()
    }

    override suspend fun canAttemptClassification(): Boolean {
        return !isAppCheckTemporarilyBlocked() && configProvider.isAvailableForSync()
    }

    private fun initModel(modelName: String) {
        generativeModel = firebaseAiModelFactory.create(
            modelName = modelName,
            generationConfig = generationConfig {
                temperature = 0.1f  // 낮은 온도로 일관된 분류
                maxOutputTokens = 4096
            }
        )
    }

    /**
     * 가게명 목록을 카테고리로 분류
     * Rate Limit (429) 에러 발생 시 지수 백오프로 재시도
     *
     * @param storeNames 분류할 가게명 목록
     * @return Map<가게명, 카테고리>
     */
    override suspend fun classifyStoreNames(storeNames: List<String>): Map<String, String> =
        withContext(Dispatchers.IO) {
            if (!configProvider.isAvailableForSync()) {
                MoneyTalkLogger.w("Firebase AI Logic 서비스가 비활성화됨")
                return@withContext emptyMap()
            }
            if (isAppCheckTemporarilyBlocked()) {
                MoneyTalkLogger.w("App Check 인증 실패 쿨다운 중이라 카테고리 AI 호출을 생략함")
                return@withContext emptyMap()
            }

            val currentModelConfig = configProvider.modelConfig
            if (generativeModel == null || currentModelConfig != cachedModelConfig) {
                cachedModelConfig = currentModelConfig
                initModel(currentModelConfig.categoryClassifier)
            }

            val model = generativeModel
            if (model == null) {
                return@withContext emptyMap()
            }

            // 사용 가능한 카테고리 목록 (지출 카테고리 + 커스텀)
            val categories = categoryProvider.getExpenseDisplayNames()

            // 참조 리스트 미리 로드 (배치마다 중복 호출 방지)
            val referenceText = try {
                categoryReferenceProvider.getCategoryClassificationReference()
            } catch (e: Exception) {
                ""
            }

            // 배치 처리 (카테고리는 prompt가 길어 작은 배치가 wall time에 유리)
            val results = mutableMapOf<String, String>()
            val batches = storeNames.distinct().chunked(CATEGORY_BATCH_SIZE)

            val batchResults = coroutineScope {
                batches.mapIndexed { index, batch ->
                    async {
                        llmSemaphore.withPermit {
                            processBatchWithRetry(
                                model,
                                batch,
                                categories,
                                index,
                                batches.size,
                                referenceText
                            )
                        }
                    }
                }.awaitAll()
            }

            val failedBatches = mutableListOf<Int>()
            for ((index, result) in batchResults.withIndex()) {
                val (batchResult, _) = result
                if (batchResult != null) {
                    batchResult.forEach { (store, category) ->
                        results[store] = category
                    }
                } else {
                    failedBatches.add(index + 1)
                }
            }

            if (failedBatches.isNotEmpty()) {
                MoneyTalkLogger.w("총 ${failedBatches.size}개 배치 처리 실패: $failedBatches")
            }

            results
        }

    /**
     * 지수 백오프 재시도 로직이 적용된 배치 처리
     */
    /**
     * @return Pair(결과 맵 or null, 429 발생 여부)
     */
    private suspend fun processBatchWithRetry(
        model: GenerativeModel,
        batch: List<String>,
        categories: List<String>,
        batchIndex: Int,
        totalBatches: Int,
        referenceText: String = "",
        approved: suspend () -> Boolean = { true },
        maxAttempts: Int = MAX_RETRIES
    ): Pair<Map<String, String>?, Boolean> {
        var lastException: Exception? = null
        var currentDelay = RETRY_BASE_DELAY_MS
        var hitRateLimit = false

        for (attempt in 1..maxAttempts) {
            try {
                if (isAppCheckTemporarilyBlocked()) return null to hitRateLimit
                val prompt = buildClassificationPrompt(batch, categories, referenceText)

                if (!awaitRequestSlot() || !approved()) return null to hitRateLimit
                val response = model.generateContent(prompt)

                val text = response.text

                if (text != null) {
                    val parsed = CategoryBatchRows.parse(text, batch, categories.toSet())
                    return parsed to hitRateLimit
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                lastException = e
                val errorMessage = e.message ?: ""

                MoneyTalkLogger.e("=== ERROR [배치 ${batchIndex + 1}/$totalBatches, 시도 $attempt] ===")
                MoneyTalkLogger.e("에러 클래스: ${e.javaClass.name}")
                if (maxAttempts > 1) MoneyTalkLogger.e("에러 메시지: $errorMessage")

                val isAppCheckFailure = FirebaseAiRateLimitPolicy.isAppCheckFailure(
                    errorClassName = e.javaClass.name,
                    errorMessage = errorMessage
                )
                if (isAppCheckFailure) {
                    blockAppCheckRequests()
                    MoneyTalkLogger.e("App Check 인증 실패로 즉시 실패 처리")
                    break
                }

                // Rate Limit 에러인지 확인
                val isRateLimitError = FirebaseAiRateLimitPolicy.isRateLimitError(
                    errorClassName = e.javaClass.name,
                    errorMessage = errorMessage
                )

                if (isRateLimitError) {
                    hitRateLimit = true

                    if (attempt < maxAttempts) {
                        // 지수 백오프 + jitter (1초 → 2초 → 4초, max 30초)
                        val jitter = Random.nextLong(0, 500)
                        val retryAfterMs = FirebaseAiRateLimitPolicy.retryAfterMillis(errorMessage)
                        val actualDelay = min(
                            (retryAfterMs ?: currentDelay) + jitter,
                            MAX_RETRY_DELAY_MS
                        )
                        deferRequests(actualDelay)
                        MoneyTalkLogger.w("⚠️ 429 Rate Limit 발생! (GeminiCategoryRepository.classifyStoreNames 배치 ${batchIndex + 1}/$totalBatches) ${actualDelay}ms 후 재시도 ($attempt/$MAX_RETRIES)"
                        )
                        delay(actualDelay)
                        currentDelay *= 2
                    } else {
                        MoneyTalkLogger.e("❌ 최대 재시도 횟수($MAX_RETRIES) 초과 (GeminiCategoryRepository.classifyStoreNames)"
                        )
                    }
                } else {
                    // Rate Limit이 아닌 다른 에러는 바로 실패 처리
                    MoneyTalkLogger.e("비 Rate Limit 에러로 즉시 실패 처리")
                    break
                }
            }
        }

        MoneyTalkLogger.e("배치 ${batchIndex + 1} 최종 실패: ${lastException?.javaClass?.simpleName}")
        return null to hitRateLimit
    }

    private fun buildClassificationPrompt(
        storeNames: List<String>,
        categories: List<String>,
        referenceText: String = ""
    ): String {
        val categoriesText =
            categories.mapIndexed { idx, cat -> "${idx + 1}. $cat" }.joinToString("\n")
        val storeNamesText = CategoryBatchRows.format(storeNames)
        return context.getString(
            R.string.prompt_category_classification,
            categoriesText,
            referenceText,
            storeNamesText
        )
    }

    /**
     * 단일 가게명 분류
     */
    override suspend fun classifySingleStore(storeName: String): String? {
        val result = classifyStoreNames(listOf(storeName))
        return result[storeName]
    }

    override suspend fun prepareReceiptClassifier() =
        prepareReceipt(::canAttemptClassification, configProvider::stillAvailableForReceipt, ::classifyReadyReceipt)

    private suspend fun classifyReadyReceipt(storeName: String, approved: suspend () -> Boolean): String? =
        withContext(Dispatchers.IO) {
            if (isAppCheckTemporarilyBlocked()) return@withContext null
            val config = configProvider.modelConfig
            if (generativeModel == null || config != cachedModelConfig) {
                cachedModelConfig = config
                initModel(config.categoryClassifier)
            }
            val model = generativeModel ?: return@withContext null
            llmSemaphore.withPermit {
                processBatchWithRetry(model, listOf(storeName), ReceiptCategoryPolicy.labels,
                    0, 1, approved = approved, maxAttempts = 1).first?.get(storeName)
            }
        }

    override suspend fun classifyIncomeSources(
        incomeDescriptions: Map<String, String>
    ): Map<String, String> = withContext(Dispatchers.IO) {
        if (!configProvider.isAvailableForSync()) {
            MoneyTalkLogger.w("Firebase AI Logic 서비스가 비활성화됨 (수입 분류)")
            return@withContext emptyMap()
        }
        if (isAppCheckTemporarilyBlocked()) {
            MoneyTalkLogger.w("App Check 인증 실패 쿨다운 중이라 수입 카테고리 AI 호출을 생략함")
            return@withContext emptyMap()
        }

        val currentModelConfig = configProvider.modelConfig
        if (generativeModel == null || currentModelConfig != cachedModelConfig) {
            cachedModelConfig = currentModelConfig
            initModel(currentModelConfig.categoryClassifier)
        }

        val model = generativeModel ?: return@withContext emptyMap()

        val incomeCategories = categoryProvider.getIncomeDisplayNames()
        val items = incomeDescriptions.entries.toList()
        val results = mutableMapOf<String, String>()
        val batches = items.chunked(INCOME_BATCH_SIZE)

        val batchResults = coroutineScope {
            batches.mapIndexed { index, batch ->
                async {
                    llmSemaphore.withPermit {
                        processIncomeBatchWithRetry(model, batch, incomeCategories, index, batches.size)
                    }
                }
            }.awaitAll()
        }

        for ((batchResult, _) in batchResults) {
            if (batchResult != null) {
                results.putAll(batchResult)
            }
        }

        results
    }

    private suspend fun processIncomeBatchWithRetry(
        model: GenerativeModel,
        batch: List<Map.Entry<String, String>>,
        categories: List<String>,
        batchIndex: Int,
        totalBatches: Int
    ): Pair<Map<String, String>?, Boolean> {
        var lastException: Exception? = null
        var currentDelay = RETRY_BASE_DELAY_MS
        var hitRateLimit = false

        for (attempt in 1..MAX_RETRIES) {
            try {
                if (isAppCheckTemporarilyBlocked()) return null to hitRateLimit
                val prompt = buildIncomeClassificationPrompt(batch, categories)
                if (!awaitRequestSlot()) return null to hitRateLimit
                val response = model.generateContent(prompt)
                val text = response.text

                if (text != null) {
                    val parsed = CategoryBatchRows.parse(text, batch.map { it.key }, categories.toSet())
                    return parsed to hitRateLimit
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                lastException = e
                val errorMessage = e.message ?: ""
                val isAppCheckFailure = FirebaseAiRateLimitPolicy.isAppCheckFailure(
                    errorClassName = e.javaClass.name,
                    errorMessage = errorMessage
                )
                if (isAppCheckFailure) {
                    blockAppCheckRequests()
                    break
                }

                val isRateLimitError = FirebaseAiRateLimitPolicy.isRateLimitError(
                    errorClassName = e.javaClass.name,
                    errorMessage = errorMessage
                )

                if (isRateLimitError) {
                    hitRateLimit = true
                    if (attempt < MAX_RETRIES) {
                        val jitter = Random.nextLong(0, 500)
                        val retryAfterMs = FirebaseAiRateLimitPolicy.retryAfterMillis(errorMessage)
                        val actualDelay = min(
                            (retryAfterMs ?: currentDelay) + jitter,
                            MAX_RETRY_DELAY_MS
                        )
                        deferRequests(actualDelay)
                        MoneyTalkLogger.w("429 Rate Limit (수입분류 배치 ${batchIndex + 1}/$totalBatches) ${actualDelay}ms 후 재시도")
                        delay(actualDelay)
                        currentDelay *= 2
                    }
                } else {
                    break
                }
            }
        }

        MoneyTalkLogger.e("수입 분류 배치 ${batchIndex + 1} 최종 실패: ${lastException?.message}")
        return null to hitRateLimit
    }

    private suspend fun awaitRequestSlot(): Boolean {
        requestThrottleMutex.withLock {
            if (isAppCheckTemporarilyBlocked()) return false
            val now = SystemClock.elapsedRealtime()
            val waitMs = nextRequestAtElapsedRealtime - now
            if (waitMs > 0) delay(waitMs)
            if (isAppCheckTemporarilyBlocked()) return false
            nextRequestAtElapsedRealtime = SystemClock.elapsedRealtime() + MIN_REQUEST_INTERVAL_MS
            return true
        }
    }

    private suspend fun deferRequests(delayMs: Long) {
        requestThrottleMutex.withLock {
            val deferredUntil = SystemClock.elapsedRealtime() + delayMs
            nextRequestAtElapsedRealtime = maxOf(nextRequestAtElapsedRealtime, deferredUntil)
        }
    }

    private fun isAppCheckTemporarilyBlocked(): Boolean {
        return appCheckCircuit.isBlocked()
    }

    private fun blockAppCheckRequests() {
        appCheckCircuit.blockFor(APP_CHECK_FAILURE_COOLDOWN_MS)
        MoneyTalkLogger.w("App Check 인증 실패로 카테고리 AI 호출을 15분간 중단함")
    }

    private fun buildIncomeClassificationPrompt(
        items: List<Map.Entry<String, String>>,
        categories: List<String>
    ): String {
        val categoriesText = categories.mapIndexed { idx, cat -> "${idx + 1}. $cat" }.joinToString("\n")
        val itemsText = CategoryBatchRows.format(items.map { it.value })
        return context.getString(R.string.prompt_income_classification, categoriesText, itemsText)
    }
}

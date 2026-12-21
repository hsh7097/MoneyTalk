package com.sanha.moneytalk.feature.home.data

import android.content.Context
import com.sanha.moneytalk.core.database.dao.ExpenseDao
import com.sanha.moneytalk.core.firebase.PlayAiConsent
import com.sanha.moneytalk.core.model.CategoryProvider
import com.sanha.moneytalk.core.util.MoneyTalkLogger
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Provider
import javax.inject.Singleton

/** OpenAI 가게명 인덱스. 장부와 기존 로컬 모델 벡터를 수정하지 않는다. */
@Singleton
class PersonalStoreIndex @Inject constructor(
    @ApplicationContext private val context: Context,
    private val expenses: ExpenseDao,
    private val mappings: CategoryRepository,
    private val categories: CategoryProvider,
    private val remote: Provider<LunaCategoryRepository>
) {
    internal val enabled get() = PlayAiConsent.useOpenAi(context)
    internal val classifier: GeminiCategoryRepository get() = remote.get()
    private val cache by lazy { StoreVectorCache(context) }

    private suspend fun eligibleNames(): List<String> = withContext(Dispatchers.IO) {
        expenses.getMerchantNamesForEmbedding().mapNotNull(PersonalStoreMatcher::key).distinct()
    }

    suspend fun hasPending(): Boolean {
        if (!enabled) return false
        val names = eligibleNames()
        if (cache.missing(names).isNotEmpty()) return true
        MoneyTalkLogger.storeIndexCounts(names.size, 0, 0)
        return false
    }

    suspend fun migrate() {
        if (!enabled) return
        val names = eligibleNames()
        val missing = cache.missing(names)
        if (missing.isNotEmpty()) cache.resolve(missing, remote.get()::fetchStoreVectors)
        // 성공 응답 수와 기기에 실제로 저장된 건수를 구분한다.
        val remaining = if (missing.isEmpty()) 0 else missing.size - cache.read(missing).size
        MoneyTalkLogger.storeIndexCounts(names.size, missing.size, remaining)
    }

    internal suspend fun match(names: List<String>, allowRemote: Boolean): Map<String, String> {
        if (!enabled || names.isEmpty()) return emptyMap()
        return withContext(Dispatchers.IO) {
            val keys = names.distinct().mapNotNull { name ->
                PersonalStoreMatcher.key(name)?.let { name to it }
            }
            if (keys.isEmpty()) return@withContext emptyMap()
            val queries = keys.map { it.second }.distinct()
            val vectors = if (allowRemote) {
                cache.resolve(queries, remote.get()::fetchStoreVectors)
            } else {
                cache.read(queries)
            }
            if (vectors.isEmpty()) return@withContext emptyMap()

            val labels = PersonalStoreMatcher.labels(mappings.getAllMappingsOnce(), categories.getValidExpenseNames())
            val references = cache.read(labels.keys.toList())
            if (references.isEmpty()) return@withContext emptyMap()
            val results = mutableMapOf<String, String>()
            for ((name, key) in keys) {
                ensureActive()
                val vector = vectors[key] ?: continue
                val category = PersonalStoreMatcher.match(key, vector, references, labels) ?: continue
                results[name] = category
            }
            results
        }
    }

    internal suspend fun count(): Int = if (enabled) cache.count() else 0

    suspend fun clear() {
        cache.clear()
    }
}

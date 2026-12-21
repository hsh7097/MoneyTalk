package com.sanha.moneytalk.feature.home.data

import com.sanha.moneytalk.core.database.entity.CategoryMappingEntity
import com.sanha.moneytalk.core.model.Category
import com.sanha.moneytalk.core.util.StoreNameNormalizer
import java.util.concurrent.ConcurrentHashMap

/** 학습한 가게명은 공백·대소문자만 무시한다. 부분 일치는 사용자가 만든 거래처 규칙에서만 허용한다. */
internal class ExpenseCategoryLookup(mappings: List<CategoryMappingEntity>) {
    private val categories = ConcurrentHashMap<String, String>(mappings.size)

    init {
        val best = HashMap<String, CategoryMappingEntity>(mappings.size)
        for (mapping in mappings) {
            val key = StoreNameNormalizer.normalizeForComparison(mapping.storeName)
            if (key.isEmpty() || !isUsable(mapping.category)) continue
            val current = best[key]
            if (current == null || priority.compare(mapping, current) > 0) {
                best[key] = mapping
            }
        }
        best.forEach { (key, mapping) -> categories[key] = mapping.category }
    }

    operator fun get(storeName: String): String? =
        categories[StoreNameNormalizer.normalizeForComparison(storeName)]

    /** 원격 분류 중 사용자가 직접 고친 결과를 늦게 도착한 자동 분류로 덮지 않는다. */
    fun remember(storeName: String, category: String, userChoice: Boolean = false) {
        val key = StoreNameNormalizer.normalizeForComparison(storeName)
        if (key.isEmpty() || !isUsable(category)) return
        if (userChoice) categories[key] = category else categories.putIfAbsent(key, category)
    }

    companion object {
        private val priority = compareBy<CategoryMappingEntity>({ it.source == "user" }, { it.updatedAt }, { it.id })

        fun isUsable(category: String): Boolean =
            category.isNotBlank() && category != Category.UNCLASSIFIED.displayName
    }
}

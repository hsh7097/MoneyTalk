package com.sanha.moneytalk.feature.home.data

import com.sanha.moneytalk.core.database.entity.CategoryMappingEntity
import com.sanha.moneytalk.core.model.Category
import com.sanha.moneytalk.core.similarity.StoreNameSimilarityPolicy

/** 이름만 벡터화한다. 분류는 매번 최신 매핑을 사용하며 유사도 결과를 연쇄 전파하지 않는다. */
internal object PersonalStoreMatcher {
    fun key(name: String): String? = StoreEmbeddingPayload.normalize(name)
        ?.takeUnless { CategoryClassifierServiceImpl.isTransferPattern(it) }

    fun labels(rows: List<CategoryMappingEntity>, valid: Set<String>): Map<String, String> {
        val byKey = rows.groupBy { key(it.storeName) }
        return buildMap {
            for ((name, mappings) in byKey) {
                if (name == null) continue
                val manual = mappings.filter { it.source == "user" }
                val category = if (manual.isNotEmpty()) {
                    manual.maxWith(compareBy({ it.updatedAt }, { it.id })).category
                } else {
                    mappings.filter { it.source in setOf("local", "gemini", "luna") }
                        .map { it.category }.distinct().singleOrNull() ?: continue
                }
                if (category in valid && category != Category.ETC.displayName &&
                    ExpenseCategoryLookup.isUsable(category)
                ) put(name, category)
            }
        }
    }

    /** 벡터는 StoreVectorCache에서 단위 길이 검증을 마친 같은 모델의 값만 받는다. */
    fun match(
        name: String,
        query: FloatArray,
        references: Map<String, FloatArray>,
        labels: Map<String, String>
    ): String? {
        var match: String? = null
        for ((candidate, vector) in references) {
            val category = labels[candidate] ?: continue
            if (vector.size != query.size) continue
            var score = 0f
            for (i in query.indices) score += query[i] * vector[i]
            if (!score.isFinite() || score < StoreNameSimilarityPolicy.PERSONAL_AUTO_APPLY) continue
            // 한쪽 이름에만 서비스명이 붙은 경우(쿠팡/쿠팡이츠 등)는 전파하지 않는다.
            if (name != candidate && (candidate.startsWith(name) || name.startsWith(candidate))) continue
            if (match != null && match != category) return null
            match = category
        }
        return match
    }
}

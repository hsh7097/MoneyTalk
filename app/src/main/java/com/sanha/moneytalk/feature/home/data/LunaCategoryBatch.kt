package com.sanha.moneytalk.feature.home.data

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.sanha.moneytalk.core.model.Category
import com.sanha.moneytalk.core.util.StoreNameNormalizer
import java.text.Normalizer

/** 원본 DB 키는 기기에 남기고 응답은 이 요청의 1부터 시작하는 순번으로만 연결한다. */
internal class LunaCategoryBatch private constructor(
    private val kind: String,
    private val rows: List<Pair<String, String>>,
    private val categories: List<String>
) {
    fun encode(): ByteArray {
        val json = JsonObject()
        json.addProperty("kind", kind)
        json.add("items", com.google.gson.JsonArray().apply { rows.forEach { add(it.second) } })
        json.add("categories", com.google.gson.JsonArray().apply { categories.forEach { add(it) } })
        return json.toString().toByteArray()
    }

    fun parse(text: String): Map<String, String> {
        val values = JsonParser.parseString(text).asJsonObject.getAsJsonArray("items")
        require(values.size() == rows.size)
        val results = mutableMapOf<String, String>()
        values.forEach {
            val item = it.asJsonObject
            val number = item.getAsJsonPrimitive("id")
            val label = item.getAsJsonPrimitive("category")
            require(number.isNumber && label.isString)
            val key = rows[number.asString.toInt() - 1].first
            require(label.asString in categories && key !in results)
            results[key] = label.asString
        }
        return results
    }

    companion object {
        private val blocked = Regex(
            """[\p{Cc}\p{Cf}\p{Cs}\p{Zl}\p{Zp}]|\p{Nd}(?:[\s.,/()\-]*\p{Nd}){6}|@|https?://|\d[\d,]*\s*원""",
            RegexOption.IGNORE_CASE
        )

        private fun safe(value: String, limit: Int): Boolean =
            value.isNotBlank() && value.length <= limit &&
                !blocked.containsMatchIn(Normalizer.normalize(value, Normalizer.Form.NFKC))

        const val MAX_TEXT_LENGTH = 120
        fun canSend(value: String): Boolean = safe(value, MAX_TEXT_LENGTH)

        fun create(
            income: Boolean,
            items: Map<String, String>,
            labels: List<String>
        ): List<LunaCategoryBatch> {
            fun categoryKey(label: String) =
                StoreNameNormalizer.normalizeForComparison(Normalizer.normalize(label, Normalizer.Form.NFKC))
            val categories = labels.filter {
                it.trim() == it && safe(it, 32) && categoryKey(it) != Category.UNCLASSIFIED.displayName
            }.distinctBy(::categoryKey)
            if (categories.size !in 1..80) return emptyList()
            return items.filterValues(::canSend).toList()
                .chunked(if (income) 50 else 13)
                .map { LunaCategoryBatch(if (income) "income" else "expense", it, categories) }
        }
    }
}


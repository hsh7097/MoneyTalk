package com.sanha.moneytalk.feature.home.data

/** 응답 순서와 거래처 표기에 의존하지 않는 배치 내 행 식별자. */
internal object CategoryBatchRows {
    private val lineBreak = Regex("[\\r\\n\\u0085\\u2028\\u2029]+")

    fun format(values: List<String>): String =
        values.mapIndexed { index, value ->
            "R${index + 1}: ${value.replace(lineBreak, " ")}"
        }.joinToString("\n")

    fun parse(
        response: String,
        keys: List<String>,
        categories: Set<String>
    ): Map<String, String> {
        val rows = keys.mapIndexed { index, key -> "R${index + 1}" to key }.toMap()
        val seen = mutableSetOf<String>()
        val results = mutableMapOf<String, String>()
        for (line in response.lineSequence()) {
            val id = line.substringBefore(':').trim()
            val key = rows[id] ?: continue
            val category = line.substringAfter(':', "").trim()
            if (!seen.add(key)) {
                results.remove(key)
            } else if (category.isNotBlank() && category in categories) {
                results[key] = category
            }
        }
        return results
    }
}


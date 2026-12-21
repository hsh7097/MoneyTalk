package com.sanha.moneytalk.feature.home.data

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonToken
import java.io.StringReader
import java.text.Normalizer

internal object StoreEmbeddingPayload {
    private const val MODEL = "text-embedding-3-large"
    private const val DIMENSIONS = 768
    private const val MAX_NAMES = 48

    // functions/embeddings.js와 같은 순서로 검사하고, 기기에서는 마스킹된 이름도 제외한다.
    private val control = Regex("""[\p{Cc}\p{Cf}\p{Cs}\p{Zl}\p{Zp}]""")
    private val letter = Regex("""[가-힣ㄱ-ㅎㅏ-ㅣᄀ-ᇿa-z]""")
    private val blocked = Regex(
        """\p{Nd}(?:[.,/()\-]*\p{Nd}){6}|@|://|www\.|\.[a-z]{2,}(?:[./?#:]|$)|\p{Sc}|""" +
            """\p{Nd}(?:[천만]?원|krw|usd|엔|달러|유로)|(?:krw|usd)\p{Nd}"""
    )
    private val masked = Regex("""[가-힣][*○●•]|[*○●•][가-힣]|^[a-z]{0,3}[*○●•]+[a-z]{0,3}$""")

    fun normalize(input: String): String? {
        if (input.length > 120 || control.containsMatchIn(input)) return null
        val name = Normalizer.normalize(input, Normalizer.Form.NFKC).lowercase().filterNot(Char::isWhitespace)
        return name.takeIf {
            it.length <= 120 && letter.containsMatchIn(it) &&
                !blocked.containsMatchIn(it) && !masked.containsMatchIn(it)
        }
    }

    fun encode(names: List<String>): ByteArray? {
        if (names.size !in 1..MAX_NAMES) return null
        val normalized = names.map { normalize(it) ?: return null }
        if (normalized.distinct().size != names.size) return null
        val json = JsonObject()
        json.add("names", JsonArray().apply { normalized.forEach { add(it) } })
        return json.toString().toByteArray()
    }

    fun decode(text: String, expectedCount: Int): List<FloatArray> {
        require(expectedCount in 1..MAX_NAMES)
        return JsonReader(StringReader(text)).use { reader ->
            val seen = mutableSetOf<String>()
            var vectors = emptyList<FloatArray>()
            reader.beginObject()
            while (reader.hasNext()) {
                val field = reader.nextName()
                require(seen.add(field))
                when (field) {
                    "model" -> require(reader.peek() == JsonToken.STRING && reader.nextString() == MODEL)
                    "dimensions" -> require(
                        reader.peek() == JsonToken.NUMBER && reader.nextString() == DIMENSIONS.toString()
                    )
                    "vectors" -> {
                        reader.beginArray()
                        vectors = List(expectedCount) { readVector(reader) }
                        reader.endArray()
                    }
                    else -> throw IllegalArgumentException()
                }
            }
            reader.endObject()
            require(seen.size == 3 && reader.peek() == JsonToken.END_DOCUMENT)
            vectors
        }
    }

    private fun readVector(reader: JsonReader): FloatArray {
        reader.beginArray()
        val vector = FloatArray(DIMENSIONS) {
            require(reader.peek() == JsonToken.NUMBER)
            val value = reader.nextDouble().toFloat()
            require(value.isFinite() && value in -1f..1f)
            value
        }
        reader.endArray()
        require(vector.any { it != 0f })
        return vector
    }
}

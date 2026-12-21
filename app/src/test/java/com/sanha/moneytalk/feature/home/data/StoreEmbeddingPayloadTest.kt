package com.sanha.moneytalk.feature.home.data

import com.google.gson.JsonParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StoreEmbeddingPayloadTest {
    private val model = "text-embedding-3-large"

    @Test
    fun onlyNormalizedMerchantNamesAreEncodedInOriginalOrder() {
        val names = listOf(" 가상 약국 ", "ＣaFe West", "GS25", "11번가", "㈜가게")
        val json = JsonParser.parseString(checkNotNull(StoreEmbeddingPayload.encode(names)).decodeToString())
            .asJsonObject
        assertEquals(setOf("names"), json.keySet())
        assertEquals(
            listOf("가상약국", "cafewest", "gs25", "11번가", "(주)가게"),
            json.getAsJsonArray("names").map { it.asString }
        )
    }

    @Test
    fun invalidPrivateOrMaskedNamesAreRejectedBeforeEncoding() {
        for (name in listOf(
            "123", " ", "카\n페", "카\u200B페", "카\u2028페", "가".repeat(121),
            "카페1234567", "가게 123-456-78", "가게１２３４５６７", "가게123/45.678",
            "가게 1,000원", "가게 5만원", "1달러 결제", "₩100 카페", "KRW 250 가게",
            "email@example.com", "HTTPS://example.com", "www.shop.kr", "shop.kr/path",
            "홍*동", "김**", "이 ○ 수", "김＊현님", "송금/이●수", "*지수", "A**N"
        )) {
            assertNull(name, StoreEmbeddingPayload.normalize(name))
            assertNull(StoreEmbeddingPayload.encode(listOf("식당", name)))
        }
    }

    @Test
    fun countAndUniquenessLimitsMatchServer() {
        val names = List(48) { "가".repeat(118) + it }
        assertTrue(StoreEmbeddingPayload.encode(names) != null)
        assertNull(StoreEmbeddingPayload.encode(emptyList()))
        assertNull(StoreEmbeddingPayload.encode(names + "한도초과"))
        assertNull(StoreEmbeddingPayload.encode(listOf("cafe", "Ca Fe")))
        assertNull(StoreEmbeddingPayload.encode(listOf("㈜가게", "(주)가게")))
    }

    @Test
    fun responseMaintainsVectorOrderRegardlessOfObjectFieldOrder() {
        val text = """{"vectors":[${vector("-1")},${vector("1")}],"dimensions":768,"model":"$model"}"""
        val vectors = StoreEmbeddingPayload.decode(text, 2)
        assertEquals(2, vectors.size)
        assertEquals(768, vectors.first().size)
        assertEquals(-1f, vectors.first().first(), 0f)
        assertEquals(1f, vectors.last().first(), 0f)
    }

    @Test
    fun malformedOrPartialResponsesNeverPopulateCache() {
        val valid = vector("1")
        val body = """{"model":"$model","dimensions":768,"vectors":[$valid]}"""
        for (invalid in listOf(
            body.replace(model, "text-embedding-3-small"),
            body.replace("768", "3072"),
            body.replace("768", "\"768\""),
            body.replace(valid, ""),
            body.replace(valid, "$valid,$valid"),
            body.replace(valid, "[1]"),
            body.replace(valid, vector("0")),
            body.replace(valid, vector("\"1\"")),
            body.replace(valid, vector("NaN")),
            body.replace(valid, vector("1e100")),
            body.replaceFirst("{", """{"model":"$model","""),
            body.replaceFirst("{", """{"unexpected":1,"""),
            body + "{}"
        )) {
            assertTrue(runCatching { StoreEmbeddingPayload.decode(invalid, 1) }.isFailure)
        }
        assertTrue(runCatching { StoreEmbeddingPayload.decode(body, 2) }.isFailure)
    }

    private fun vector(first: String) = "[$first" + ",0".repeat(767) + "]"
}

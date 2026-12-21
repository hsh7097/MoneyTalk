package com.sanha.moneytalk.feature.home.data

import com.google.gson.JsonParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LunaCategoryBatchTest {
    private val categories = listOf("식비", "의료/건강", "생활", "내 취미")
    private val rows = mapOf("id1" to "스마일-세탁소", "id2" to "스마일-약국")

    @Test
    fun onlyMinimalDataIsEncodedAndReorderedResponsesMapById() {
        val batch = LunaCategoryBatch.create(false, rows, categories).single()
        val input = String(batch.encode())
        assertFalse(input.contains("id1"))
        val json = JsonParser.parseString(input).asJsonObject
        assertEquals(setOf("kind", "items", "categories"), json.keySet())
        assertEquals(rows.values.toList(), json.getAsJsonArray("items").map { it.asString })
        assertEquals(
            mapOf("id1" to "생활", "id2" to "의료/건강"),
            batch.parse("""{"items":[{"id":2,"category":"의료/건강"},{"id":1,"category":"생활"}]}""")
        )
    }

    @Test
    fun blocksSensitiveValuesAndPreventsOversizedBatches() {
        val unsafe = listOf("010-0000-0000", "가게 1,000원", "a@example.org", "HTTPS://a.org", "２３４５６７８", "A\nB", "A".repeat(121))
        assertTrue(LunaCategoryBatch.create(true, rows, listOf("미 분류")).isEmpty())
        assertTrue(LunaCategoryBatch.create(true, unsafe.associateWith { it }, categories).isEmpty())
        val input = (1..51).associate { it.toString() to "은행 / 입금 / 이자" }
        assertEquals(2, LunaCategoryBatch.create(true, input, categories).size)
        assertEquals(4, LunaCategoryBatch.create(false, input, categories).size)
    }

    @Test
    fun incomePreflightMatchesBatchFilterAndKeepsSafeGroups() {
        val inputs = listOf("입금 / 이자", "계좌 123-4567", "가".repeat(120), "나".repeat(121))
        val allowed = inputs.filter(LunaCategoryBatch::canSend)
        assertEquals(listOf(inputs.first(), inputs[2]), allowed)
        val batch = LunaCategoryBatch.create(true, inputs.associateWith { it }, categories).single()
        val json = JsonParser.parseString(String(batch.encode())).asJsonObject
        assertEquals(allowed, json.getAsJsonArray("items").map { it.asString })
    }

    @Test
    fun duplicateUnknownPartialOrInvalidResponsesNeverUpdateTransactions() {
        val batch = LunaCategoryBatch.create(false, rows, categories).single()
        val first = """{"id":1,"category":"생활"}"""
        for (last in listOf(first, """{"id":0,"category":"생활"}""", """{"id":2,"category":"의료"}""",
            """{"id":2,"category":""}""", """{"id":1.5,"category":"식비"}""")) {
            assertTrue(runCatching { batch.parse("""{"items":[$first,$last]}""") }.isFailure)
        }
        assertTrue(runCatching { batch.parse("""{"items":[$first]}""") }.isFailure)
    }
}


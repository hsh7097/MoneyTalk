package com.sanha.moneytalk.feature.home.data

import com.sanha.moneytalk.core.database.entity.CategoryMappingEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PersonalStoreMatcherTest {
    private val valid = setOf("식비", "쇼핑", "미분류", "기타")
    private val query = floatArrayOf(1f, 0f)

    @Test
    fun excludesTransfersAndSensitiveInput() {
        assertNull(PersonalStoreMatcher.key("계좌 이체"))
        assertNull(PersonalStoreMatcher.key("김*수"))
        assertNull(PersonalStoreMatcher.key("국민 123-456-789"))
        assertEquals("abc상점", PersonalStoreMatcher.key("ＡＢＣ 상점"))
    }

    @Test
    fun latestUserChoiceWinsWithoutReembedding() {
        val rows = listOf(
            row("ABC", "식비", "user", 1),
            row("a b c", "쇼핑", "user", 2),
            row("abc", "식비", "luna", 3)
        )
        assertEquals(mapOf("abc" to "쇼핑"), PersonalStoreMatcher.labels(rows, valid))
    }

    @Test
    fun ignoresConflictsObsoleteCategoriesAndVectorChains() {
        val rows = listOf(
            row("a", "식비", "gemini"), row("A", "쇼핑", "luna"),
            row("b", "식비", "vector"), row("c", "쇼핑", "propagated"),
            row("d", "기타", "local"), row("e", "미분류", "user"),
            row("f", "삭제된맞춤", "user"), row("g", "식비", "luna")
        )
        assertEquals(mapOf("g" to "식비"), PersonalStoreMatcher.labels(rows, valid))
    }

    @Test
    fun acceptsOnlyStrongAgreementAndSeparatesServiceSuffixes() {
        val labels = mapOf("abc강남점" to "식비", "상점" to "쇼핑", "쿠팡" to "쇼핑")
        val good = mapOf("abc강남점" to floatArrayOf(0.98f, 0.199f))
        val weak = mapOf("상점" to floatArrayOf(0.96f, 0.28f))
        assertEquals("식비", PersonalStoreMatcher.match("abc잠실점", query, good + weak, labels))
        assertNull(PersonalStoreMatcher.match("abc잠실점", query, weak, labels))
        assertNull(PersonalStoreMatcher.match("abc잠실점", query, good + ("상점" to query), labels))
        assertNull(PersonalStoreMatcher.match("쿠팡이츠", query, mapOf("쿠팡" to query), labels))
    }

    private fun row(name: String, label: String, source: String, updated: Long = 0L) =
        CategoryMappingEntity(storeName = name, category = label, source = source, updatedAt = updated)
}

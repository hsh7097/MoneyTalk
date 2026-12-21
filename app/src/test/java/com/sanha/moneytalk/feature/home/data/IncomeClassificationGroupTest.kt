package com.sanha.moneytalk.feature.home.data

import com.sanha.moneytalk.core.database.dao.PendingIncomeClassification
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

class IncomeClassificationGroupTest {
    private val row = PendingIncomeClassification(123456, "가상회사", "입금", "가상회사에서 입금", "사업수입")

    @Test
    fun sameSenderCanHaveIndependentTypesAndDescriptions() {
        val groups = IncomeClassificationGroup.from(
            listOf(
                row, row.copy(id = 2),
                row.copy(id = 3, type = "보너스", previousCategory = null),
                row.copy(id = 4, description = "인세", previousCategory = "용돈"),
                row.copy(id = 5, source = "다른회사", previousCategory = null)
            )
        )
        assertEquals(listOf(listOf(123456L, 2L), listOf(3L), listOf(4L), listOf(5L)), groups.map { it.ids })
        assertEquals(listOf("사업수입", null, "용돈", null), groups.map { it.reusableCategory() })
    }

    @Test
    fun unusableSourcesAndGenericCategoriesDoNotTeachNewRows() {
        for (source in listOf("", "  ", "계좌입금", "123456", "잔액 10,000원")) {
            assertNull(group(row.copy(source = source)).reusableCategory())
        }
        for (category in listOf(null, "", "기타수입", "미분류")) {
            assertNull(group(row.copy(previousCategory = category)).reusableCategory())
        }
    }

    @Test
    fun requestIncludesOnlyContextAndDoesNotRepeatGeneratedDescriptions() {
        assertEquals("가상회사 / 입금", group(row).requestText())
        assertEquals("가상회사 / 입금 / 중고 판매", group(row.copy(description = "중고\n판매")).requestText())
        assertNull(group(row.copy(source = "", description = "입금")).requestText())
        assertEquals("입금 / 원고료", group(row.copy(source = "", description = "원고료")).requestText())
    }

    @Test
    fun keysDoNotOverlapOrUseSenderNamesAndTransactionIds() {
        val keys = listOf(1, 10, 100, 1000, 10000, 100000, 1000000).map {
            IncomeClassificationGroup.requestKey(it)
        }
        assertEquals(keys.size, keys.toSet().size)
        for (key in keys) {
            assertFalse(keys.any { it != key && key.contains(it) })
            assertFalse(key.contains(row.id.toString()) || key.contains(row.source))
        }
    }

    private fun group(item: PendingIncomeClassification) = IncomeClassificationGroup.from(listOf(item)).single()
}

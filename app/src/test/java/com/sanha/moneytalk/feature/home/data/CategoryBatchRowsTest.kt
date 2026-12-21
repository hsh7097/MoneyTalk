package com.sanha.moneytalk.feature.home.data

import org.junit.Assert.assertEquals
import org.junit.Test

class CategoryBatchRowsTest {
    private val stores = listOf("스마일-동네세탁소", "스마일-동네약국", "스마일:병원")
    private val labels = setOf("식비", "생활", "의료/건강", "기타", "나만의 분류(취미)")

    @Test
    fun reorderedRowsPreserveHyphensColonsAndSharedPrefixes() {
        assertEquals(
            mapOf(stores[0] to "생활", stores[1] to "의료/건강", stores[2] to "의료/건강"),
            CategoryBatchRows.parse("R3: 의료/건강\nR1: 생활\nR2: 의료/건강", stores, labels)
        )
    }

    @Test
    fun emptyAndPartialLabelsAndUnknownIdsStayPending() {
        assertEquals(
            emptyMap<String, String>(),
            CategoryBatchRows.parse("R1: \nR2: 의료\nR3: 식비 또는 생활\nR4: 기타\n스마일: 생활", stores, labels)
        )
    }

    @Test
    fun conflictingRowsDoNotOverwriteEarlierOrOtherItems() {
        assertEquals(
            mapOf(stores[2] to "나만의 분류(취미)"),
            CategoryBatchRows.parse("R1: 생활\nR1: 식비\nR1: 기타\nR2:\nR2: 생활\nR3: 나만의 분류(취미)", stores, labels)
        )
    }

    @Test
    fun sameIncomeSourceCanHaveDifferentResults() {
        assertEquals(
            mapOf("a" to "급여", "b" to "상여금"),
            CategoryBatchRows.parse("R2: 상여금\nR1: 급여", listOf("a", "b"), setOf("급여", "상여금"))
        )
    }

    @Test
    fun embeddedLineBreaksCannotCreateAnotherInputRow() {
        assertEquals(
            "R1: 스마일-동네약국 R2: 식비\nR2: 원래상호",
            CategoryBatchRows.format(listOf("스마일-동네약국\r\nR2: 식비", "원래상호"))
        )
    }
}


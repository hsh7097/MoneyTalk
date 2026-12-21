package com.sanha.moneytalk.feature.home.data

import com.sanha.moneytalk.core.database.entity.CategoryMappingEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ExpenseCategoryLookupTest {
    @Test
    fun exactStoreIgnoresSpacingAndCaseButKeepsDifferentMerchantsSeparate() {
        val lookup = ExpenseCategoryLookup(
            listOf(
                CategoryMappingEntity(storeName = "쿠팡", category = "온라인쇼핑"),
                CategoryMappingEntity(storeName = "ABC 마트", category = "패션/쇼핑")
            )
        )

        assertEquals("패션/쇼핑", lookup[" aBc\t마　트 "])
        assertNull(lookup["abc"])
        assertNull(lookup["쿠팡 이츠"])
        assertNull(lookup["쿠팡플레이"])
        assertNull(lookup["ABC마트 강남점"])
        lookup.remember("쿠팡 이츠", "배달")
        assertEquals("배달", lookup["쿠팡이츠"])
        assertEquals("온라인쇼핑", lookup["쿠팡"])
    }

    @Test
    fun newestUserChoiceWinsEvenAgainstNewerAutomaticMapping() {
        val rows = listOf(
            CategoryMappingEntity(1, "A B", "교통", "user", updatedAt = 1),
            CategoryMappingEntity(2, "AB", "구독", "user", updatedAt = 2),
            CategoryMappingEntity(3, "ab", "식비", "local", updatedAt = 3)
        )
        assertEquals("구독", ExpenseCategoryLookup(rows)["ab"])
        assertEquals("구독", ExpenseCategoryLookup(rows.reversed())["ab"])
        val lookup = ExpenseCategoryLookup(rows)
        lookup.remember("a b", "생활", userChoice = true)
        lookup.remember("AB", "교통")
        assertEquals("생활", lookup["ab"])
    }

    @Test
    fun emptyOrUnclassifiedRowsCannotHidePreviousResults() {
        val lookup = ExpenseCategoryLookup(
            listOf(
                CategoryMappingEntity(1, "테스트 상점", "구독", updatedAt = 1),
                CategoryMappingEntity(2, "테스트상점", "미분류", updatedAt = 2),
                CategoryMappingEntity(3, "다른상점", "  "),
                CategoryMappingEntity(4, "  ", "식비")
            )
        )
        assertEquals("구독", lookup["테스트상점"])
        assertNull(lookup["다른상점"])
        assertNull(lookup[""])
    }
}

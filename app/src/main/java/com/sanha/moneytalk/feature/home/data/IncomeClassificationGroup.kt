package com.sanha.moneytalk.feature.home.data

import com.sanha.moneytalk.core.database.dao.PendingIncomeClassification
import com.sanha.moneytalk.core.model.Category
import com.sanha.moneytalk.core.sms.SmsIncomeParser

/** 같은 송금인이 보낸 급여, 상여, 기타 입금도 유형과 설명이 다르면 따로 분류한다. */
internal class IncomeClassificationGroup private constructor(
    val sample: PendingIncomeClassification,
    val ids: List<Long>
) {
    fun reusableCategory(): String? {
        if (SmsIncomeParser.isInvalidIncomeSource(sample.source.trim())) return null
        return sample.previousCategory?.takeUnless {
            it.isBlank() || it == Category.INCOME_UNCLASSIFIED.displayName || it == Category.INCOME_ETC.displayName
        }
    }

    /** 파서가 만든 기본 설명은 출처와 유형을 반복하므로 생략한다. */
    fun requestText(): String? = with(sample) {
        val detail = description.trim().takeUnless {
            it.isEmpty() || it == type || it == source || it == "${source}에서 $type"
        }
        if (source.isBlank() && detail == null) return@with null
        listOfNotNull(source, type, detail).filter { it.isNotBlank() }
            .joinToString(" / ") { it.replace('\n', ' ').replace('\r', ' ').trim() }
    }

    companion object {
        fun from(rows: List<PendingIncomeClassification>): List<IncomeClassificationGroup> =
            rows.groupBy { Triple(it.source, it.type, it.description) }.values.map { group ->
                IncomeClassificationGroup(group.first(), group.map { it.id })
            }

        /** 출처 중복과 부분 문자열 매칭을 피하고, 로컬 행 ID를 요청에 노출하지 않는다. */
        fun requestKey(index: Int): String = "I${index.toString().padStart(6, '0')}X"
    }
}

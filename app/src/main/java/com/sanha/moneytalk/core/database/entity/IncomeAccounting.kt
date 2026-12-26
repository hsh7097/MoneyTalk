package com.sanha.moneytalk.core.database.entity

// 구버전 행은 원본과 연결 키를 백업에만 남긴다. 일반 수입으로 바꾸지 않는다.
internal val IncomeEntity.isArchivedIncome: Boolean
    get() = type == "환불" || refundExpenseSmsId != null || refundReviewDismissed

val IncomeEntity.isEarnedIncome: Boolean get() = !isArchivedIncome && transferPeerSmsId == null

fun Iterable<IncomeEntity>.earnedIncome(): Int = sumOf { if (it.isEarnedIncome) it.amount else 0 }

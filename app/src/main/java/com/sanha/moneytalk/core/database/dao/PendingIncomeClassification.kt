package com.sanha.moneytalk.core.database.dao

/** 수입 분류에 필요한 열만 조회한다. 원문, 메모, 금액 등은 포함하지 않는다. */
data class PendingIncomeClassification(
    val id: Long,
    val source: String,
    val type: String,
    val description: String,
    val previousCategory: String?
)

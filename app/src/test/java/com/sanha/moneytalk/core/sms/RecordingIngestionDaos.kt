package com.sanha.moneytalk.core.sms

import com.sanha.moneytalk.core.database.dao.ExpenseDao
import com.sanha.moneytalk.core.database.dao.IncomeDao
import com.sanha.moneytalk.core.database.entity.ExpenseEntity
import com.sanha.moneytalk.core.database.entity.IncomeEntity
import java.lang.reflect.Proxy

internal inline fun <reified T> unusedQueries(): T = Proxy.newProxyInstance(
    T::class.java.classLoader, arrayOf(T::class.java)
) { _, method, _ -> throw AssertionError("Unexpected query ${method.name}") } as T

/** 실제 DAO의 자동 저장 메서드를 호출하고 Room 쿼리만 메모리로 대체한다. */
internal class RecordingIncomeDao : IncomeDao by unusedQueries<IncomeDao>() {
    val rows = linkedMapOf<Long, IncomeEntity>()
    override suspend fun insertIngested(income: IncomeEntity) = super<IncomeDao>.insertIngested(income)
    override suspend fun existsBySmsId(smsId: String) = rows.values.any { it.smsId == smsId }
    override suspend fun insert(income: IncomeEntity): Long {
        val id = rows.size + 1L
        rows[id] = income.copy(id = id)
        return id
    }
    override suspend fun getIncomeBySmsId(smsId: String) = rows.values.singleOrNull { it.smsId == smsId }
    override suspend fun getIncomesByDateRangeOnce(startTime: Long, endTime: Long) =
        rows.values.filter { it.dateTime in startTime..endTime }
}

internal class RecordingExpenses : ExpenseDao by unusedQueries<ExpenseDao>() {
    val rows = mutableListOf<ExpenseEntity>()
    override suspend fun isArchivedSource(key: String) = false
    override suspend fun hasArchivedReference(key: String) = false
    override suspend fun insertAllIngested(expenses: List<ExpenseEntity>) =
        super<ExpenseDao>.insertAllIngested(expenses)
    override suspend fun insertIngested(
        expense: ExpenseEntity, reconcileExisting: Boolean, keepDuplicateCategory: Boolean
    ) = super<ExpenseDao>.insertIngested(expense, reconcileExisting, keepDuplicateCategory)
    override suspend fun insert(expense: ExpenseEntity): Long {
        rows += expense
        return rows.size.toLong()
    }
    override suspend fun getExpenseBySmsId(smsId: String) = rows.singleOrNull { it.smsId == smsId }
    override suspend fun getExpensesByDateRangeOnce(startTime: Long, endTime: Long) =
        rows.filter { it.dateTime in startTime..endTime }
}

package com.sanha.moneytalk.core.database

import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import com.google.gson.Gson
import com.sanha.moneytalk.core.database.entity.ExpenseEntity
import com.sanha.moneytalk.core.database.entity.ExpenseSplit
import com.sanha.moneytalk.core.database.entity.IncomeEntity
import com.sanha.moneytalk.core.transfer.OwnTransferService
import com.sanha.moneytalk.core.util.BackupData
import com.sanha.moneytalk.core.util.DataBackupManager
import com.sanha.moneytalk.core.util.DateUtils
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ArchivedIncomeCompatibilityTest {
    @Test
    fun legacyJsonRetainsTheOriginalAndTheSplitWithoutRestoringAdjustments() = runBlocking<Unit>(Dispatchers.IO) {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val january = DateUtils.getCustomMonthPeriod(2026, 1, 1)
        val february = DateUtils.getCustomMonthPeriod(2026, 2, 1)
        val purchase = ExpenseEntity(
            amount = 100_000, storeName = "합성서점", category = "교육", cardName = "KB",
            dateTime = january.first + 1_000, originalSms = "", smsId = "purchase"
        )
        val archive = IncomeEntity(
            amount = 40_000, type = "환불", description = "승인취소", isRecurring = false,
            dateTime = february.first + 1_000, smsId = "cancel", refundExpenseSmsId = purchase.smsId
        )
        val salary = archive.copy(amount = 2_000_000, type = "급여", description = "급여", smsId = "salary", refundExpenseSmsId = null)
        for (split in listOf(null, ExpenseSplit(90_000, 30_000, 3))) {
            val payment = if (split == null) purchase else purchase.copy(amount = 120_000, split = split)
            val old = if (split == null) archive else archive.copy(amount = 30_000)
            val json = DataBackupManager.createBackupJson(listOf(payment), listOf(old, salary), 0, 1)
            val source = Gson().fromJson(json, com.google.gson.JsonObject::class.java)
            // v9 백업에는 검토 제외 필드가 없다.
            if (split == null) source.getAsJsonArray("incomes").forEach {
                it.asJsonObject.remove("refundReviewDismissed")
            }
            val backup = Gson().fromJson(source, BackupData::class.java)
            val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
            try {
                val expenses = db.expenseDao()
                val incomes = db.incomeDao()
                OwnTransferService(db).restoreTransactions(
                    DataBackupManager.convertToExpenseEntities(backup.expenses),
                    DataBackupManager.convertToIncomeEntities(backup.incomes), emptyList(), emptyList()
                )
                val kept = expenses.getAllExpensesOnce().single()
                assertEquals(payment.amount, kept.amount)
                assertEquals(split, kept.split)
                val expected = if (split == null) 100_000 else 60_000
                assertEquals(expected, kept.spendingAmount)
                assertEquals(expected, expenses.getTotalExpenseByDateRange(january.first, january.second))
                assertEquals(0, expenses.getTotalExpenseByDateRange(february.first, february.second) ?: 0)
                assertEquals(2_000_000, incomes.getTotalIncomeByDateRange(february.first, february.second))
                assertEquals("salary", incomes.getAllIncomesOnce().single().smsId)
                assertTrue(incomes.searchIncomes("환불").isEmpty())
                assertNull(incomes.getIncomeBySmsId("cancel"))
                assertNull(incomes.insertIngested(salary.copy(smsId = "cancel")))
                assertEquals(0, incomes.deleteDuplicates())
                val preserved = incomes.getIncomesForBackup().single { it.smsId == "cancel" }
                assertEquals(old.refundExpenseSmsId, preserved.refundExpenseSmsId)
                assertEquals(old.amount, preserved.amount)
                assertEquals(old.type, preserved.type)
                expenses.insertIngested(payment.copy(amount = 1), reconcileExisting = true)
                assertEquals(kept, expenses.getExpenseById(kept.id))
                expenses.insertAll(listOf(
                    purchase.copy(amount = 1_600_000_000, smsId = "big-1"),
                    purchase.copy(amount = 1_400_000_000, smsId = "big-2")
                ))
                assertEquals(3_000_000_000L + expected,
                    expenses.getExpenseSumByCategory(january.first, january.second).single().total)
            } finally {
                db.close()
            }
        }
    }
}

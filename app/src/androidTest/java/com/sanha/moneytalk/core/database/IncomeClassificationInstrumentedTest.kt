package com.sanha.moneytalk.core.database

import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import com.sanha.moneytalk.core.database.entity.CustomCategoryEntity
import com.sanha.moneytalk.core.database.entity.ExpenseEntity
import com.sanha.moneytalk.core.database.entity.IncomeEntity
import com.sanha.moneytalk.core.model.Category
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class IncomeClassificationInstrumentedTest {
    private val db = Room.inMemoryDatabaseBuilder(
        InstrumentationRegistry.getInstrumentation().targetContext, AppDatabase::class.java
    ).build()
    private val dao = db.incomeDao()
    private val categories = Category.incomeEntries.map { it.displayName }
    private val row = IncomeEntity(
        id = 1, amount = 10_000, type = "입금", source = "가상회사",
        description = "인세", isRecurring = false, dateTime = 1_800_000_000_000L
    )

    @After
    fun close() = db.close()

    @Test
    fun historyMustAgreeOnSourceTypeDescriptionAndValidIncomeCategory() = runBlocking(Dispatchers.IO) {
        dao.insertAll(
            listOf(
                row, row.copy(id = 2, category = "사업수입"),
                row.copy(id = 3, type = "급여", category = "급여"),
                row.copy(id = 4, description = "상여", category = "상여금"),
                row.copy(id = 5, source = "다른회사", category = "급여"),
                row.copy(id = 6, type = "환불")
            )
        )
        assertEquals("사업수입", dao.getPendingClassifications(categories).single().previousCategory)
        dao.insert(row.copy(id = 7, category = "급여"))
        assertNull(dao.getPendingClassifications(categories).single().previousCategory)
        dao.updateCategory(2, "원고료")
        dao.updateCategory(7, "원고료")
        assertNull(dao.getPendingClassifications(categories).single().previousCategory)
        db.customCategoryDao().insert(CustomCategoryEntity(displayName = "원고료", emoji = "", categoryType = "INCOME"))
        assertEquals("원고료", dao.getPendingClassifications(categories).single().previousCategory)
    }

    @Test
    fun pendingWritesProtectUserEditsRefundsNewRowsAndOwnTransfers() = runBlocking(Dispatchers.IO) {
        dao.insertAll((1L..6L).map { row.copy(id = it) })
        val pending = dao.getPendingClassifications(categories)
        dao.updateCategory(2, "급여")
        dao.updateRow(row.copy(id = 3, description = "다른 설명"))
        dao.updateRow(row.copy(id = 4, type = "환불"))
        db.expenseDao().insert(
            ExpenseEntity(
                amount = row.amount, storeName = row.source, category = "이체", cardName = "KB",
                dateTime = row.dateTime, originalSms = "출금", smsId = "withdrawal"
            )
        )
        dao.updateRow(row.copy(id = 5, transferPeerSmsId = "withdrawal"))
        dao.updateRow(row.copy(id = 6, source = "다른회사"))
        dao.insert(row.copy(id = 7))

        val updated = dao.classifyPendingIncomes(
            pending.map { it.id }, row.source, row.type, row.description, "사업수입"
        )
        assertEquals(1, updated)
        assertEquals("사업수입", dao.getIncomeById(1)?.category)
        assertEquals("급여", dao.getIncomeById(2)?.category)
        for (id in listOf(3L, 5L, 6L, 7L)) assertEquals("미분류", dao.getIncomeById(id)?.category)
        assertEquals(null, dao.getIncomeById(4))
        assertEquals("미분류", dao.getIncomesForBackup().single { it.id == 4L }.category)
        assertEquals(setOf(3L, 6L, 7L), dao.getPendingClassifications(categories).map { it.id }.toSet())
    }
}

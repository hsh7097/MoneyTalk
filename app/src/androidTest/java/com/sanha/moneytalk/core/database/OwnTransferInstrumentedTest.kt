package com.sanha.moneytalk.core.database

import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import com.google.gson.Gson
import com.sanha.moneytalk.core.database.entity.ExpenseEntity
import com.sanha.moneytalk.core.database.entity.IncomeEntity
import com.sanha.moneytalk.core.database.entity.TransferPairKey
import com.sanha.moneytalk.core.database.entity.isIncludedInExpenseStats
import com.sanha.moneytalk.core.refund.RefundLedger
import com.sanha.moneytalk.core.refund.RefundLinkService
import com.sanha.moneytalk.core.refund.VisibleTransactions
import com.sanha.moneytalk.core.refund.earnedIncome
import com.sanha.moneytalk.core.sms.SmsInput
import com.sanha.moneytalk.core.transfer.OwnTransferService
import com.sanha.moneytalk.core.transfer.TransferAction
import com.sanha.moneytalk.core.util.BackupData
import com.sanha.moneytalk.core.util.DataBackupManager
import com.sanha.moneytalk.feature.chat.analysis.SpendingAnalysis
import com.sanha.moneytalk.feature.history.ui.HistoryTransactionListMapper
import com.sanha.moneytalk.feature.history.ui.SortOrder
import com.sanha.moneytalk.feature.history.ui.TransactionListItem
import com.sanha.moneytalk.feature.home.data.IncomeRepository
import com.sanha.moneytalk.feature.transactionlist.ui.TransactionDetailFilter
import com.sanha.moneytalk.feature.transactionlist.ui.TransactionDetailListFilters
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class OwnTransferInstrumentedTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private lateinit var db: AppDatabase
    private lateinit var service: OwnTransferService
    private val time = 1_797_300_000_000L
    private val month = time - 60_000L..time + 60_000L
    private val visible = VisibleTransactions(emptySet(), emptySet())
    private val outText = "[카카오뱅크] 출금 50,000원 가상송금 잔액 99,000원"
    private val inText = "[KB]12/15 12:00\n123456**789\n가상송금\n입금\n50,000\n잔액123,000"
    private val debit = ExpenseEntity(
        id = 101, amount = 50_000, storeName = "가상송금", category = "이체", cardName = "카카오뱅크",
        originalSms = outText, senderAddress = "15993333", smsId = SmsInput.key("15993333", outText, time),
        dateTime = time, transactionType = "TRANSFER", transferDirection = "WITHDRAWAL", memo = "출금 메모"
    )
    private val credit = IncomeEntity(
        id = 201, amount = debit.amount, type = "입금", description = "가상송금 입금", source = "가상송금",
        isRecurring = false, originalSms = inText, senderAddress = "16449999", memo = "입금 메모",
        smsId = SmsInput.key("16449999", inText, time + 1_999), dateTime = time
    )
    private val expenseDao get() = db.expenseDao()
    private val incomeDao get() = db.incomeDao()

    @Before
    fun before() {
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
        service = OwnTransferService(db)
    }

    @After
    fun after() {
        db.close()
    }

    private suspend fun fixture(out: ExpenseEntity = debit, incoming: IncomeEntity = credit) {
        expenseDao.insert(out)
        incomeDao.insert(incoming)
    }

    private suspend fun review() = service.load(month, visible)

    private suspend fun link() {
        assertTrue(service.apply(review().candidates.single(), TransferAction.LINK))
    }

    @Test
    fun linkExcludesBothWithoutDeletingOrChangingCategoriesAndUndoRestoresExactRows() = runBlocking(Dispatchers.IO) {
        fixture()
        val first = review().candidates.single()
        assertEquals(50_000, expenseDao.getTotalExpenseByDateRange(month.first, month.last))
        assertEquals(50_000, incomeDao.getTotalIncomeByDateRange(month.first, month.last))
        assertTrue(service.apply(first, TransferAction.LINK))
        assertFalse(service.apply(first, TransferAction.LINK))
        val pair = review().linked.single()
        assertEquals(debit.copy(transferPeerSmsId = credit.smsId), pair.withdrawal)
        assertEquals(credit.copy(transferPeerSmsId = debit.smsId), pair.deposit)
        assertNull(expenseDao.getTotalExpenseByDateRange(month.first, month.last))
        assertNull(incomeDao.getTotalIncomeByDateRange(month.first, month.last))
        assertTrue(expenseDao.getExpenseSumByCategory(month.first, month.last).isEmpty())
        assertTrue(expenseDao.getDailyTotals(month.first, month.last).isEmpty())
        assertTrue(incomeDao.getDailyTotals(month.first, month.last).isEmpty())
        assertTrue(incomeDao.getMonthlyTotals().isEmpty())
        assertTrue(expenseDao.getMonthlyTotals().isEmpty())
        assertTrue(service.apply(pair, TransferAction.UNLINK))
        assertEquals(debit, expenseDao.getAllExpensesOnce().single())
        assertEquals(credit, incomeDao.getAllIncomesOnce().single())
    }

    @Test
    fun searchLedgerFiltersAndSpendingAnalysisAgree() = runBlocking(Dispatchers.IO) {
        fixture(debit.copy(transactionType = "EXPENSE", category = "미분류", transferDirection = ""))
        link()
        val out = expenseDao.searchExpenses("내 계좌 이체")
        val incoming = incomeDao.searchIncomes("내 계좌 이체")
        assertEquals(1, out.size)
        assertEquals(1, incoming.size)
        assertFalse(out.single().isIncludedInExpenseStats())
        assertEquals(0, incoming.earnedIncome())
        assertEquals(0, incomeDao.getUnclassifiedIncomeCount())
        val analysis = SpendingAnalysis.build(out, incoming, RefundLedger(), month, LongRange.EMPTY)
        assertEquals(0L, analysis.total)
        assertEquals(0L, analysis.income)
        assertTrue(analysis.unclassified.isEmpty())
        val mapper = HistoryTransactionListMapper(context)
        for (sort in SortOrder.entries) {
            assertTrue(mapper.build(out, incoming, sort, true, true, false).isEmpty())
            val items = mapper.build(out, incoming, sort, false, false, true)
            assertEquals(out.single(), items.filterIsInstance<TransactionListItem.ExpenseItem>().single().expense)
            assertEquals(incoming.single(), items.filterIsInstance<TransactionListItem.IncomeItem>().single().income)
            val headers = items.filterIsInstance<TransactionListItem.Header>()
            assertTrue(headers.isNotEmpty())
            assertTrue(headers.all { it.expenseTotal == 0 && it.incomeTotal == 0 })
        }
        val onlyTransfers = TransactionDetailFilter(
            showExpenses = false, showIncomes = false, showTransfers = true, transferCategories = setOf("내계좌이체")
        )
        assertEquals(2, TransactionDetailListFilters.buildItems(
            out, incoming, onlyTransfers, emptySet(), emptySet()
        ).size)
        assertTrue(TransactionDetailListFilters.buildItems(
            out, incoming, TransactionDetailFilter(showTransfers = false), emptySet(), emptySet()
        ).isEmpty())
    }

    @Test
    fun choosingBetweenCandidatesIsAtomicEvenWithConcurrentTaps() = runBlocking(Dispatchers.IO) {
        fixture()
        incomeDao.insert(credit.copy(id = 202, smsId = SmsInput.key("16449999", inText, time + 2_000)))
        val choices = review().candidates
        assertEquals(2, choices.size)
        assertTrue(choices.all { it.ambiguous })
        val applied = choices.map { async { service.apply(it, TransferAction.LINK) } }.awaitAll()
        assertEquals(1, applied.count { it })
        assertEquals(1, review().linked.size)
        assertTrue(review().candidates.isEmpty())
        assertEquals(50_000, incomeDao.getAllIncomesOnce().earnedIncome())
    }

    @Test
    fun dismissOnlyHidesExactPairAndCanBeUndone() = runBlocking(Dispatchers.IO) {
        fixture()
        val first = review().candidates.single()
        assertTrue(service.apply(first, TransferAction.DISMISS))
        assertFalse(service.apply(first, TransferAction.LINK))
        assertEquals(1, review().dismissed.size)
        assertEquals(50_000, incomeDao.getAllIncomesOnce().earnedIncome())
        assertTrue(expenseDao.getAllExpensesOnce().single().isIncludedInExpenseStats())
        incomeDao.insert(credit.copy(id = 202, smsId = SmsInput.key("16449999", inText, time + 1_005)))
        assertEquals(202L, review().candidates.single().deposit.id)
        assertTrue(service.apply(review().dismissed.single(), TransferAction.SHOW_AGAIN))
        assertEquals(2, review().candidates.size)
        assertTrue(service.apply(first, TransferAction.DISMISS))
        expenseDao.deleteById(debit.id)
        assertTrue(service.dismissed().isEmpty())
    }

    @Test
    fun manualExclusionSurvivesUndoAndMemoChangesDoNotClearThePair() = runBlocking(Dispatchers.IO) {
        val out = debit.copy(isExcludedFromStats = true)
        fixture(out)
        link()
        expenseDao.update(out.copy(memo = "수정"))
        incomeDao.update(credit.copy(memo = "수정"))
        val latest = review().linked.single()
        assertTrue(service.apply(latest, TransferAction.UNLINK))
        assertEquals(out.copy(memo = "수정"), expenseDao.getAllExpensesOnce().single())
        assertEquals(credit.copy(memo = "수정"), incomeDao.getAllIncomesOnce().single())
    }

    @Test
    fun staleSelectionAndChangesToAmountsCannotHideOneSide() = runBlocking(Dispatchers.IO) {
        fixture()
        val pair = review().candidates.single()
        incomeDao.updateMemo(credit.id, "변경")
        assertFalse(service.apply(pair, TransferAction.LINK))
        link()
        assertEquals(0, expenseDao.updateAmount(debit.id, 1))
        incomeDao.update(credit.copy(amount = 100))
        assertNull(expenseDao.getAllExpensesOnce().single().transferPeerSmsId)
        assertNull(incomeDao.getAllIncomesOnce().single().transferPeerSmsId)
        assertEquals(100, incomeDao.getAllIncomesOnce().earnedIncome())
        assertEquals(50_000, expenseDao.getTotalExpenseByDateRange(month.first, month.last))
    }

    @Test
    fun deletingEitherRecordRestoresTheOtherEvenForBulkDeletes() = runBlocking(Dispatchers.IO) {
        fixture()
        link()
        expenseDao.deleteById(debit.id)
        assertEquals(credit, incomeDao.getAllIncomesOnce().single())
        expenseDao.insert(debit)
        link()
        incomeDao.deleteAll()
        assertEquals(debit, expenseDao.getAllExpensesOnce().single())
    }

    @Test
    fun linkedPairIsNotEvidenceForDeletingAnUnrelatedManualRow() = runBlocking(Dispatchers.IO) {
        fixture()
        link()
        val manual = debit.copy(id = 102, smsId = "manual_102", originalSms = "", senderAddress = "", memo = null)
        expenseDao.insert(manual)
        assertTrue(expenseDao.getDuplicateExpenses().isEmpty())
        assertEquals(0, expenseDao.deleteDuplicates())
        assertEquals(manual, expenseDao.getExpenseById(manual.id))
        assertEquals(1, review().linked.size)
        assertEquals(50_000, expenseDao.getTotalExpenseByDateRange(month.first, month.last))
    }

    @Test
    fun sameSmsRescanAndLateOtherSourcesKeepUserDecision() = runBlocking(Dispatchers.IO) {
        fixture()
        link()
        expenseDao.insertIngested(debit.copy(amount = 999, category = "오류"), reconcileExisting = true)
        incomeDao.reconcileIngested(credit.copy(type = "환불", amount = 123), null)
        incomeDao.markRefundDeposit(credit.id)
        val pair = review().linked.single()
        assertEquals(debit, pair.withdrawal.copy(transferPeerSmsId = null))
        assertEquals(credit, pair.deposit.copy(transferPeerSmsId = null))
    }

    @Test
    fun refundAndTransferCannotUseSameWithdrawal() = runBlocking(Dispatchers.IO) {
        val out = debit.copy(transactionType = "EXPENSE", transferDirection = "")
        fixture(out)
        val first = review().candidates.single()
        val refund = credit.copy(
            id = 203, smsId = "refund", type = "환불", originalSms = "환불완료", senderAddress = out.senderAddress
        )
        incomeDao.insert(refund)
        val refunds = RefundLinkService(db, IncomeRepository(incomeDao))
        val option = refunds.choices(refund, listOf(out)).single()
        assertTrue(refunds.link(refund, option))
        assertFalse(service.apply(first, TransferAction.LINK))
        assertTrue(review().candidates.isEmpty())
        assertTrue(refunds.unlink(refund.copy(refundExpenseSmsId = out.smsId)))
        link()
        assertFalse(refunds.link(refund, option))
        assertTrue(refunds.choices(refund, expenseDao.getAllExpensesOnce()).isEmpty())
    }

    @Test
    fun fullBackupRevalidatesSmsKeysAndPartialExportDoesNotHideMoney() = runBlocking(Dispatchers.IO) {
        fixture()
        link()
        val linked = review().linked.single()
        fun backup(receipts: List<IncomeEntity>) = Gson().fromJson(
            DataBackupManager.createBackupJson(listOf(linked.withdrawal), receipts, 0, 1), BackupData::class.java
        )
        val full = backup(listOf(linked.deposit))
        assertEquals(credit.smsId, full.expenses.single().transferPeerSmsId)
        assertNull(backup(emptyList()).expenses.single().transferPeerSmsId)
        expenseDao.deleteAll()
        incomeDao.deleteAll()
        val rows = DataBackupManager.convertToExpenseEntities(full.expenses)
        val receipts = DataBackupManager.convertToIncomeEntities(full.incomes)
        service.restoreTransactions(rows, receipts, listOf(linked.key), emptyList())
        assertEquals(linked.key, review().linked.single().key)
        assertTrue(review().linked.single().deposit.id != credit.id)
        service.restoreTransactions(rows, emptyList(), emptyList(), emptyList())
        assertEquals(linked.key, review().linked.single().key)
        incomeDao.deleteAll()
        service.restoreTransactions(rows, emptyList(), listOf(linked.key), emptyList())
        assertTrue(expenseDao.getAllExpensesOnce().single().isIncludedInExpenseStats())
    }

    @Test
    fun fullBackupRestoresDismissalsWithoutHidingIncomeAndKeepsPartialExportsClean() = runBlocking(Dispatchers.IO) {
        fixture()
        val first = review().candidates.single()
        assertTrue(service.apply(first, TransferAction.DISMISS))
        val ignored = service.dismissed()
        fun backup(receipts: List<IncomeEntity>) = Gson().fromJson(
            DataBackupManager.createBackupJson(listOf(debit), receipts, 0, 1, dismissedTransfers = ignored),
            BackupData::class.java
        )
        assertNull(backup(emptyList()).expenses.single().dismissedTransferKeys)
        val full = backup(listOf(credit))
        val out = full.expenses.single()
        val keys = out.dismissedTransferKeys.orEmpty().map { TransferPairKey(out.smsId, it) }
        assertEquals(ignored, keys)
        expenseDao.deleteAll()
        incomeDao.deleteAll()
        service.restoreTransactions(
            DataBackupManager.convertToExpenseEntities(full.expenses),
            DataBackupManager.convertToIncomeEntities(full.incomes), emptyList(), keys
        )
        assertEquals(first.key, review().dismissed.single().key)
        assertEquals(50_000, incomeDao.getAllIncomesOnce().earnedIncome())
        assertEquals(50_000, expenseDao.getTotalExpenseByDateRange(month.first, month.last))
        assertTrue(service.apply(review().dismissed.single(), TransferAction.SHOW_AGAIN))
        assertEquals(first.key, review().candidates.single().key)
    }

    @Test
    fun invalidOrAmbiguousBackupNeverChoosesAnArbitraryDeposit() = runBlocking(Dispatchers.IO) {
        val a = credit.copy(smsId = "16449999_${time + 1}_1")
        val b = credit.copy(id = 202, smsId = "16449999_${time + 2}_2")
        val keys = listOf(a, b).map { TransferPairKey(debit.smsId, it.smsId.orEmpty()) }
        service.restoreTransactions(listOf(debit), listOf(a, b), keys, emptyList())
        assertTrue(review().linked.isEmpty())
        assertEquals(100_000, incomeDao.getAllIncomesOnce().earnedIncome())
    }
}

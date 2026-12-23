package com.sanha.moneytalk.feature.home.data

import androidx.room.withTransaction
import com.sanha.moneytalk.core.database.AppDatabase
import com.sanha.moneytalk.core.database.entity.ExpenseEntity
import com.sanha.moneytalk.core.model.Category
import com.sanha.moneytalk.core.model.CategoryType
import com.sanha.moneytalk.core.refund.VisibleTransactions
import com.sanha.moneytalk.core.sms.SmsFilter
import com.sanha.moneytalk.core.sms.DeletedSmsTracker
import com.sanha.moneytalk.core.sms.SmsFallbackQueue.CategoryTask
import javax.inject.Inject

/** 수신기에 원격 작업을 붙이지 않는다. OS 작업이 영수증과 사용자 분류를 확인한 후에만 결과를 반영한다. */
class InstantExpenseCategoryProcessor @Inject constructor(
    private val database: AppDatabase,
    private val mappings: CategoryRepository,
    private val rules: StoreRuleRepository,
    private val fallback: GeminiCategoryRepository,
    private val personal: PersonalStoreIndex? = null
) {
    enum class Outcome { APPLIED, DONE, RETRY }

    private val provider get() = personal?.takeIf { it.enabled }?.classifier ?: fallback

    private suspend fun candidate(task: CategoryTask): ExpenseEntity? {
        val dao = database.expenseDao()
        val row = dao.getExpenseById(task.rowId) ?: return null
        if (ReceiptCategoryPolicy.task(row)?.fingerprint != task.fingerprint ||
            DeletedSmsTracker.isDeleted(row.smsId) ||
            dao.hasLinkedRefund(row.smsId)
        ) return null
        // Read within the same Room transaction on apply. Do not acquire a repository mutex while holding it.
        val senderKey = SmsFilter.senderKey(row.senderAddress)
        if (database.smsBlockedSenderDao().getAllAddresses().any { SmsFilter.senderKey(it) == senderKey }) return null
        val visibility = VisibleTransactions(
            database.smsExclusionKeywordDao().getAllKeywords().toSet(),
            database.ownedCardDao().getExcludedCardNames().toSet()
        )
        return visibility.expenses(listOf(row)).singleOrNull()
    }

    private suspend fun savedCategory(name: String): String? =
        rules.findMatchingRule(name)?.category ?: mappings.getCategoryByStoreName(name)

    suspend fun classify(task: CategoryTask, consumeRemoteAttempt: () -> Unit = {}): Outcome {
        val original = candidate(task) ?: return Outcome.DONE
        val remote = provider
        val name = original.storeName

        suspend fun stillNeeded() = provider === remote && candidate(task) == original && savedCategory(name) == null
        val answer = if (savedCategory(name) != null) null else {
            val classifier = remote.prepareReceiptClassifier() ?: return Outcome.RETRY
            // Persist consumption before the provider sees any payload. A killed process must not resend it.
            consumeRemoteAttempt()
            classifier.classify(name, ::stillNeeded)?.takeIf { it in ReceiptCategoryPolicy.labels }
        }

        return database.withTransaction {
            if (candidate(task) != original) return@withTransaction Outcome.DONE
            val current = savedCategory(name)
            // A dispatched request with no usable answer may already have been charged. Do not replay it here.
            val category = current ?: answer?.takeIf { provider === remote } ?: return@withTransaction Outcome.DONE
            if (category.isBlank() || category == Category.UNCLASSIFIED.displayName ||
                Category.fromDisplayName(category).categoryType != CategoryType.EXPENSE
            ) return@withTransaction Outcome.DONE
            if (database.expenseDao().updateCategoryById(original.id, category) != 1) return@withTransaction Outcome.DONE
            if (current == null) mappings.saveMapping(name, category, remote.mappingSource)
            Outcome.APPLIED
        }
    }
}

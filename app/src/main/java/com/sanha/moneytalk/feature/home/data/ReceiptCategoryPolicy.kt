package com.sanha.moneytalk.feature.home.data

import com.sanha.moneytalk.core.database.entity.ExpenseEntity
import com.sanha.moneytalk.core.model.Category
import com.sanha.moneytalk.core.model.CategoryType
import com.sanha.moneytalk.core.sms.SmsFallbackQueue.CategoryTask
import java.security.MessageDigest

internal object ReceiptCategoryPolicy {
    val labels = Category.entries.filter {
        it.categoryType == CategoryType.EXPENSE && it != Category.UNCLASSIFIED
    }.map { it.displayName }

    private val merchant = Regex("""[\p{L}\p{Nd} &.'()·_/-]{1,64}""")
    private val bankingFields = Regex("잔액|잔고|계좌|승인|카드번호|일시불|누적|금액|송금|출금|입금")

    fun task(row: ExpenseEntity, popupReceivedAt: Long = 0L): CategoryTask? {
        if (row.id <= 0 || row.amount <= 0 || row.category != Category.UNCLASSIFIED.displayName ||
            row.transactionType != "EXPENSE" || row.transferDirection.isNotEmpty() ||
            row.transferPeerSmsId != null || row.isExcludedFromStats || row.smsId.isBlank() ||
            row.senderAddress.startsWith("app:") || !merchant.matches(row.storeName) ||
            row.storeName.count(Char::isDigit) > 3 || bankingFields.containsMatchIn(row.storeName) ||
            PersonalStoreMatcher.key(row.storeName) == null || !LunaCategoryBatch.canSend(row.storeName)
        ) return null
        val evidence = listOf(row.smsId, row.createdAt, row.storeName, row.dateTime, row.amount).joinToString("\u0000")
        val key = MessageDigest.getInstance("SHA-256").digest(evidence.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
        return CategoryTask(row.id, key, popupReceivedAt = popupReceivedAt)
    }
}

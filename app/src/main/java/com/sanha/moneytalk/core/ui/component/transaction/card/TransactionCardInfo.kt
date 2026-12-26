package com.sanha.moneytalk.core.ui.component.transaction.card

import com.sanha.moneytalk.R
import com.sanha.moneytalk.core.refund.isRefund
import com.sanha.moneytalk.core.refund.refundStatus
import com.sanha.moneytalk.core.refund.refundMerchant
import com.sanha.moneytalk.core.sms.RefundSmsPolicy
import com.sanha.moneytalk.core.database.entity.ExpenseEntity
import com.sanha.moneytalk.core.database.entity.IncomeEntity
import com.sanha.moneytalk.core.model.Category
import com.sanha.moneytalk.core.model.TransferDirection
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 거래 카드 UI에 필요한 데이터를 정의하는 Interface.
 * Composable은 Entity를 직접 참조하지 않고 이 Interface로 렌더링한다.
 */
interface TransactionCardInfo {
    /** 가게명 또는 수입 설명 */
    val title: String

    /** fallback subtitle ("카테고리 | 카드명" 등) — 개별 필드가 없을 때 사용 */
    val subtitle: String

    /** 거래 금액 (원 단위) */
    val amount: Int
    val originalSplitAmount: Int? get() = null

    /** true=수입, false=지출 (금액 색상 분기용) */
    val isIncome: Boolean

    val isOwnTransfer: Boolean
        get() = false

    /** 환불 상태. 원결제 검증 전에는 연결 완료로 표시하지 않는다. */
    val refundLabel: Int?
        get() = null

    val refundIssuer: Int?
        get() = null

    val returnedAmount: Int
        get() = 0

    /** 카테고리 (지출 아이콘용, 수입이면 null) */
    val category: Category?
        get() = null

    /** 이모지 아이콘 (수입용, category가 null일 때 사용) */
    val iconEmoji: String?
        get() = null

    /** 카테고리 태그 텍스트 (칩 표시용, 예: "식비") */
    val categoryTag: String?
        get() = null

    /** 시간 텍스트 (예: "18:30 PM") */
    val time: String?
        get() = null

    /** 카드명 (예: "신한카드") */
    val cardNameText: String?
        get() = null

    /** 거래 메모 (사용처 옆 보조 표기용) */
    val memoText: String?
        get() = null

    /** 고정 거래 여부 */
    val isFixed: Boolean
        get() = false

    /** 통계 제외 여부 */
    val isExcludedFromStats: Boolean
        get() = false
}

/** ExpenseEntity → TransactionCardInfo 변환 */
class ExpenseTransactionCardInfo(
    private val expense: ExpenseEntity,
    override val returnedAmount: Int = 0,
    includeDate: Boolean = false
) : TransactionCardInfo {
    private val timeFormat = SimpleDateFormat(if (includeDate) "M.dd HH:mm" else "HH:mm", Locale.getDefault())
    private val isTransferDeposit =
        expense.transactionType == "TRANSFER" &&
                expense.transferDirection == TransferDirection.DEPOSIT.dbValue
    override val isOwnTransfer = expense.transferPeerSmsId != null
    private val resolvedCategory = if (isOwnTransfer) Category.TRANSFER_SELF else Category.fromDisplayName(expense.category)
    private val isCustomCategory = resolvedCategory == Category.ETC
            && expense.category != Category.ETC.displayName

    override val title: String = expense.storeName
    override val subtitle: String = "${expense.category} | ${expense.cardName}"
    override val amount: Int = expense.spendingAmount
    override val originalSplitAmount: Int? = expense.split?.let { expense.amount }
    override val isIncome: Boolean = isTransferDeposit
    override val category: Category? = if (isCustomCategory) null else resolvedCategory
    override val iconEmoji: String? = null
    override val categoryTag: String = expense.category
    override val time: String = timeFormat.format(Date(expense.dateTime))
    override val cardNameText: String = expense.cardName
    override val memoText: String? = expense.memo?.takeIf { it.isNotBlank() }
    override val isFixed: Boolean = expense.isFixed
    override val isExcludedFromStats: Boolean = expense.isExcludedFromStats || isOwnTransfer
}

internal fun IncomeEntity.refundIssuerRes(): Int? = when (senderAddress) {
    "15993333" -> R.string.history_search_kakao
    "16449999", "15889999", "15999999" -> R.string.history_search_kb_bank
    "15881688" -> R.string.history_search_kb_card
    else -> null
}

/** IncomeEntity → TransactionCardInfo 변환 */
class IncomeTransactionCardInfo(
    private val income: IncomeEntity,
    linked: Boolean? = null
) : TransactionCardInfo {
    private val timeFormat = SimpleDateFormat("HH:mm", Locale.getDefault())

    override val refundLabel: Int? = when {
        !income.isRefund -> null
        income.refundStatus == RefundSmsPolicy.Status.PENDING -> R.string.review_pending
        income.refundStatus == RefundSmsPolicy.Status.REJECTED -> R.string.review_rejected
        linked == true -> R.string.home_refund_state_linked
        income.refundReviewDismissed -> R.string.review_hidden_label
        linked == false -> R.string.home_refund_state_open
        else -> R.string.review_refund
    }
    override val refundIssuer = if (income.isRefund) income.refundIssuerRes() else null
    override val title: String = if (income.isRefund) income.refundMerchant.ifBlank { income.type }
        else income.description.ifBlank { income.type }
    override val subtitle: String = "${income.type} | ${timeFormat.format(Date(income.dateTime))}"
    override val amount: Int = income.amount
    override val isIncome: Boolean = true
    override val isOwnTransfer = income.transferPeerSmsId != null
    override val isExcludedFromStats = isOwnTransfer
    override val category: Category? = if (isOwnTransfer) Category.TRANSFER_SELF else null
    override val iconEmoji: String = if (income.isRefund) "\u21A9" else "\uD83D\uDCB0"
    override val categoryTag: String = income.category
    override val time: String = timeFormat.format(Date(income.dateTime))
    override val memoText: String? = income.memo?.takeIf { it.isNotBlank() }
    override val isFixed: Boolean = income.isRecurring
}

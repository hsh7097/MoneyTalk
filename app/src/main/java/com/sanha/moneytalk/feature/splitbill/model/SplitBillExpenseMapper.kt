package com.sanha.moneytalk.feature.splitbill.model

import com.sanha.moneytalk.core.database.entity.ExpenseEntity
import com.sanha.moneytalk.core.model.Category
import com.sanha.moneytalk.core.model.CategoryType
import java.text.Normalizer

/** 내역 화면이 확인한 연결 환불을 차감한다. 취소/환불 수입 행은 이 입력 타입에 포함되지 않는다. */
fun ExpenseEntity.toSplitBillExpense(returnedAmount: Int): SplitBillExpense? {
    if (id <= 0 || transactionType != "EXPENSE" || transferDirection.isNotEmpty() || transferPeerSmsId != null ||
        Category.fromDisplayName(category).categoryType != CategoryType.EXPENSE ||
        category == "취소" || category == "환불" || returnedAmount < 0 || amount <= returnedAmount
    ) return null
    return SplitBillExpense(id, shareableMerchant(storeName), (amount - returnedAmount).toLong(), amount.toLong())
}

// 구형 데이터에서 상호 필드에 섞일 수 있는 문자 전문·잔액·계좌/카드번호는 공유하지 않는다.
private val merchantCharacters = Regex("""[\p{L}\p{Nd} &.'()·_/-]{1,64}""")
private val financialFields = Regex("""잔액|잔고|계좌|카드\s*번호|승인\s*(번호|금액)|일시불|누적|[0-9,]\s*원""")

private fun shareableMerchant(store: String): String {
    val name = Normalizer.normalize(store.trim(), Normalizer.Form.NFKC)
    return name.takeIf {
        merchantCharacters.matches(it) && it.any(Char::isLetter) &&
            it.count(Char::isDigit) <= 3 && !financialFields.containsMatchIn(it)
    } ?: "결제 내역"
}

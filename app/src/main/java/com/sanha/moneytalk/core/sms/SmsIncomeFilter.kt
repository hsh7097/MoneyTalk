package com.sanha.moneytalk.core.sms

import com.sanha.moneytalk.core.util.StatsExclusionClassifier
import javax.inject.Inject
import javax.inject.Singleton

/**
 * ===== SMS 수입/결제 분류 필터 =====
 *
 * 역할: 금융 SMS 중에서 결제(지출) vs 수입(입금) vs 무관(SKIP)을 분류.
 *
 * SmsPreFilter와의 관계:
 * - SmsPreFilter: "이 SMS는 금융 거래가 아님" (인증번호, 광고, 배송 등 → 임베딩 전 제거)
 * - SmsIncomeFilter: "이 SMS는 금융 거래인데, 지출인가 수입인가?"
 *
 * SmsSyncCoordinator에서 SmsPipeline 전달 전에 호출됨.
 * 수입으로 분류된 SMS는 SmsPipeline에 넣지 않고 SyncResult.incomes로 반환.
 *
 * 분류 로직:
 * 1. shouldSkip: 빈 SMS, 130자 초과, 제외 키워드 → SKIP
 * 2. 금융기관 키워드 없음 → SKIP
 * 3. 금액 패턴 없음 → SKIP
 * 4. 취소 키워드 → INCOME (출금취소 = 돈 돌아옴)
 * 5. 카드대금 실제 출금 → PAYMENT (저장 후 통계 제외)
 * 6. 수입 제외 키워드 → SKIP (자동이체출금, 출금예정 등 안내성 문구)
 * 7. 명확한 수입 키워드 → INCOME
 * 8. 결제 키워드 → PAYMENT
 * 9. 기타 수입 키워드 → INCOME
 * 10. 그 외 (금융+금액은 있지만 명시적 키워드 없음) → PAYMENT (벡터/LLM에 맡김)
 *
 * 의존성: 없음 (모든 키워드를 자체 보유, core/sms 미참조)
 *
 * @see SmsPreFilter 임베딩 전 비결제 제거 (SmsPipeline 내부)
 */
@Singleton
class SmsIncomeFilter @Inject constructor() {

    companion object {
        /**
         * SMS 최대 길이 (일반 결제 SMS는 40~100자, 안내/광고성은 130자 이상)
         *
         * ※ SmsPreFilter가 동일 길이 제한을 먼저 적용하므로 SmsSyncCoordinator 경유 시
         *   이 체크는 항상 통과함. SmsIncomeFilter를 단독으로 사용하는 경우를 위한 방어 코드.
         */
        private const val MAX_SMS_LENGTH = 130
    }

    // ===== 키워드 정의 =====

    /**
     * 금융기관 키워드 (46개)
     *
     * 카드사/은행 식별용. 이 키워드 중 하나라도 포함되어야 금융 SMS.
     * 주요 국내 카드사/은행을 포함합니다.
     */
    private val financialKeywords = setOf(
        // KB국민
        "kb", "국민", "노리",
        // 신한
        "신한", "sol", "쏠",
        // 삼성, 현대, 롯데, 하나, 우리
        "삼성", "현대", "스마일", "smile", "롯데", "하나", "우리",
        // NH농협
        "nh", "농협",
        // BC
        "bc", "비씨",
        // 씨티
        "씨티", "시티", "citi",
        // 카카오, 토스
        "카카오", "카뱅", "토스",
        // 케이뱅크
        "케이뱅크", "k뱅크",
        // IBK기업, SC제일, 수협
        "ibk", "기업", "sc제일", "제일은행", "수협",
        // 지방은행
        "광주은행", "kjb", "전북은행", "jb", "경남은행", "bnk",
        "부산은행", "대구은행", "dgb",
        // 기타 금융기관
        "새마을", "mg", "신협", "kfcc",
        "우체국", "우정", "post",
        "저축은행", "ok저축",
        // 공통
        "체크카드", "신용카드", "선불", "후불"
    )

    /** 결제 키워드 */
    private val paymentKeywords = listOf(
        "결제", "승인", "사용", "출금", "이용", "cms출"
    )

    /** 수입 키워드 */
    private val incomeKeywords = listOf(
        "입금", "이체입금", "급여", "월급", "보너스", "상여",
        "환급", "정산", "송금", "받으셨습니다", "입금되었습니다",
        "자동이체입금", "무통장입금", "계좌입금",
        "출금취소"  // 출금 취소 = 돈이 돌아옴 → 수입
    )

    /** 결제 키워드보다 먼저 볼 수 있는 명확한 수입 키워드 */
    private val priorityIncomeKeywords = listOf(
        "입금", "이체입금", "급여", "월급", "보너스", "상여",
        "환급", "정산", "받으셨습니다", "입금되었습니다",
        "자동이체입금", "무통장입금", "계좌입금"
    )

    /** 수입 제외 키워드 (자동이체 출금 안내 등) */
    private val incomeExcludeKeywords = listOf(
        "자동이체출금", "출금예정", "결제예정", "납부",
        "보험료", "카드대금", "통신료", "공과금"
    )

    /**
     * 제외 키워드 (광고/안내 필터링)
     *
     * ※ SmsPreFilter.NON_PAYMENT_KEYWORDS가 이 키워드를 모두 포함하므로
     *   SmsSyncCoordinator 경유 시 이 체크는 실질적으로 히트하지 않음.
     *   SmsIncomeFilter를 단독으로 사용하는 경우를 위한 방어 코드.
     */
    private val excludeKeywords = listOf(
        "광고", "홍보", "이벤트", "혜택안내", "포인트 적립",
        "명세서", "청구서", "이용대금",
        "결제금액", "카드대금", "결제대금", "청구금액",
        "출금 예정", "출금예정", "퇴직"
    )

    /** 금액 패턴 (사전 컴파일) */
    private val AMOUNT_PATTERN_WITH_WON = Regex("""[\d,]+\h*원""")
    private val debitAmount = Regex("""(?:^|\s)(?:승인|출금|결제)\s*[:：]?\s*\d[\d,]*\h*원(?=\s)""")
    private val accountWithdrawal = Regex(
        """^\s*(?:\[Web발신]\s*)?출금\s+\d{2}/\d{2}\h+\d{2}:\d{2}\s+[\d,]+\s+계좌\s+\d+\*+\d+\s+내용\s+"""
    )

    // ===== 사용자 제외 키워드 =====

    /** 사용자 정의 제외 키워드 (DB에서 로드, 호출자가 설정) */
    @Volatile
    private var userExcludeKeywords: Set<String> = emptySet()

    /**
     * 사용자 제외 키워드 설정
     *
     * SmsSyncCoordinator가 동기화 시작 전에 DB에서 로드하여 설정.
     * @param keywords lowercase 변환된 키워드 Set
     */
    fun setUserExcludeKeywords(keywords: Set<String>) {
        userExcludeKeywords = keywords
    }

    internal fun excludedKeyword(bodyLower: String): String? =
        userExcludeKeywords.firstOrNull { bodyLower.contains(it) }

    // ===== 분류 메소드 =====

    /**
     * SMS 본문으로 유형을 분류
     *
     * @param body SMS 본문 (SmsInput.body)
     * @return SmsType.PAYMENT, INCOME, or SKIP
     */
    fun classify(body: String): Pair<SmsType, String> = classify(body, "")

    fun classify(body: String, address: String): Pair<SmsType, String> {
        // 1. 기본 필터
        if (body.isBlank()) return SmsType.SKIP to "blank"
        if (body.length > MAX_SMS_LENGTH) return SmsType.SKIP to "tooLong(${body.length})"

        val bodyLower = body.lowercase()

        if (SmsNonTransactionNoticeFilter.isNonTransactionNotice(body)) {
            return SmsType.SKIP to "nonTransactionNotice"
        }

        val matchedUserExclude = excludedKeyword(bodyLower)
        if (matchedUserExclude != null) return SmsType.SKIP to "userExcludeKw[$matchedUserExclude]"

        if (PaymentAmountPolicy.hasForeignAmount(body) && PaymentAmountPolicy.confirmedWon(body) == null) {
            return SmsType.SKIP to "foreignAmountWithoutWon"
        }

        if (StatsExclusionClassifier.isCardBillDebitText(body, requireWonAmount = true)) {
            return SmsType.PAYMENT to "cardBillDebit"
        }

        val status = RefundSmsPolicy.status(body)
        if (status == RefundSmsPolicy.Status.PENDING) return SmsType.SKIP to "refundPending"
        if (status == RefundSmsPolicy.Status.REJECTED) return SmsType.SKIP to "refundRejected"

        val matchedExclude = excludeKeywords.firstOrNull {
            bodyLower.contains(it) &&
                !(it == "결제금액" && PaymentAmountPolicy.isWonPaymentLabel(body)) &&
                !(status == RefundSmsPolicy.Status.CONFIRMED && (it == "결제금액" || it.endsWith("대금")))
        }
        if (matchedExclude != null) return SmsType.SKIP to "excludeKw[$matchedExclude]"

        // 2. 금융기관 키워드
        // 은행명이 없는 계좌·내용·메모 양식은 상호에 우연히 금융 키워드가 있는지에 의존하지 않는다.
        if (financialKeywords.none { bodyLower.contains(it) } &&
            !(SmsFilter.senderKey(address) == "15446200" && accountWithdrawal.containsMatchIn(body))
        ) return SmsType.SKIP to "noFinancialKw"

        // 3. 금액 패턴
        val hasAmount = AMOUNT_PATTERN_WITH_WON.containsMatchIn(body) ||
            IncomeAmountParser.hasAmountLine(body) || PaymentAmountPolicy.confirmedWon(body) != null
        if (!hasAmount) return SmsType.SKIP to "noAmount"

        // 4. 취소 → 수입 (결제 키워드보다 우선)
        if (status == RefundSmsPolicy.Status.CONFIRMED) {
            return if (IncomeAmountParser.extract(body) > 0) SmsType.INCOME to "cancel"
            else SmsType.SKIP to "refundAmountUnknown"
        }

        // 5. 수입 제외 키워드 (자동이체 출금 안내 등)
        // 결제 키워드("출금")와 겹치는 안내성 문구를 먼저 제외하여 오분류 방지
        if (incomeExcludeKeywords.any { bodyLower.contains(it) }) return SmsType.SKIP to "incomeExclude"

        TransactionMessagePolicy.transferType(body)?.let { return it to "transferDirection" }

        // 6. 명확한 수입 키워드
        // "입금 ... 출금계좌"처럼 출금 키워드가 보조 설명으로 함께 오는 케이스를 우선 보정
        val matchedPriorityIncome = priorityIncomeKeywords.firstOrNull { bodyLower.contains(it) }
        if (matchedPriorityIncome != null) {
            // 승인·출금 금액 뒤 가맹점명에 '상여'나 '보너스'가 들어갈 수 있다.
            val debit = debitAmount.find(body)
            if (debit != null && body.indexOf(matchedPriorityIncome) > debit.range.last &&
                !body.contains("입금") && !body.contains("받으셨습니다")
            ) {
                return SmsType.PAYMENT to "paymentKw"
            }
            return SmsType.INCOME to "incomeKw[$matchedPriorityIncome]"
        }

        // 7. 결제 → 지출
        if (paymentKeywords.any { bodyLower.contains(it) }) return SmsType.PAYMENT to "paymentKw"

        // 8. 수입 키워드
        if (incomeKeywords.any { bodyLower.contains(it) }) return SmsType.INCOME to "incomeKw"

        // 9. 금융 키워드 + 금액은 있지만 결제/수입 키워드 없음
        // → SmsPipeline에 넘겨서 벡터/LLM으로 판단하게 함
        return SmsType.PAYMENT to "fallback"
    }

    /**
     * SMS 목록을 유형별로 분류
     *
     * @param smsList 전체 SMS 입력
     * @return Triple(결제 후보, 수입 후보, 스킵된 SMS)
     */
    fun classifyAll(
        smsList: List<SmsInput>
    ): Triple<List<SmsInput>, List<SmsInput>, List<SmsInput>> {
        val payments = mutableListOf<SmsInput>()
        val incomes = mutableListOf<SmsInput>()
        val skipped = mutableListOf<SmsInput>()

        for (sms in smsList) {
            val (type, _) = classify(sms.body, sms.address)
            when (type) {
                SmsType.PAYMENT -> payments.add(sms)
                SmsType.INCOME -> incomes.add(sms)
                SmsType.SKIP -> skipped.add(sms)
            }
        }


        return Triple(payments, incomes, skipped)
    }
}

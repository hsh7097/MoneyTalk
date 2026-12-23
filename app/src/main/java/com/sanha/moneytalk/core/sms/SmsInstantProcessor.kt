package com.sanha.moneytalk.core.sms

import com.sanha.moneytalk.core.database.OwnedCardRepository
import com.sanha.moneytalk.core.database.SmsBlockedSenderRepository
import com.sanha.moneytalk.core.database.SmsExclusionRepository
import com.sanha.moneytalk.core.database.dao.ExpenseIngestionResult
import com.sanha.moneytalk.core.database.entity.ExpenseEntity
import com.sanha.moneytalk.core.database.entity.IncomeEntity
import com.sanha.moneytalk.core.database.entity.withIngestedTransferDirection
import com.sanha.moneytalk.core.datastore.SettingsDataStore
import com.sanha.moneytalk.core.notification.SmsNotificationManager
import com.sanha.moneytalk.core.util.CardNameNormalizer
import com.sanha.moneytalk.core.util.CardVisibilityFilter
import com.sanha.moneytalk.core.util.DateUtils
import com.sanha.moneytalk.core.util.MoneyTalkLogger
import com.sanha.moneytalk.core.util.StatsExclusionClassifier
import com.sanha.moneytalk.feature.home.data.CategoryRepository
import com.sanha.moneytalk.feature.home.data.ExpenseRepository
import com.sanha.moneytalk.feature.home.data.IncomeRepository
import com.sanha.moneytalk.feature.home.data.StoreRuleRepository
import com.sanha.moneytalk.feature.spendingalert.SpendingAlertController
import com.sanha.moneytalk.feature.transactionactions.model.TransactionTarget
import dagger.Lazy
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

/**
 * SMS 수신 즉시 파싱/저장/알림을 담당하는 프로세서.
 *
 * [SmsReceiver]에서 goAsync() 범위 내에서 호출되며, 로컬 파싱만 사용하여
 * ~100ms 이내에 완료된다 (Gemini 호출 없음).
 *
 * 처리 흐름:
 * 1. 발신번호 필터 (010/070 차단)
 * 2. 사전 필터 (비결제 키워드 + 구조 검증)
 * 3. 수입/지출 분류
 * 4. Regex 룰 매칭 (지출) 또는 IncomeParser (수입)
 * 5. StoreRule 적용 (Tier 0)
 * 6. DB 저장 + 알림 표시
 *
 * smsId 형식은 [SmsReaderV2]와 동일하여 후속 배치 동기화에서 dedup 처리됨.
 */
@Singleton
class SmsInstantProcessor @Inject constructor(
    private val preFilter: SmsPreFilter,
    private val incomeFilter: SmsIncomeFilter,
    private val regexRuleMatcher: SmsRegexRuleMatcher,
    private val expenseRepository: ExpenseRepository,
    private val incomeRepository: IncomeRepository,
    private val storeRuleRepository: StoreRuleRepository,
    private val categoryRepository: CategoryRepository,
    private val smsExclusionRepository: SmsExclusionRepository,
    private val ownedCardRepository: OwnedCardRepository,
    private val notificationManager: SmsNotificationManager,
    private val settingsDataStore: SettingsDataStore,
    private val spendingAlerts: Lazy<SpendingAlertController>,
    private val blockedSenders: SmsBlockedSenderRepository
) {

    companion object {
        /** 마지막 즉시 저장 시각 (앱 콜드스타트 시 silent sync 판단용) */
        @Volatile
        var lastInstantSaveTime: Long = 0L
            private set

        /** 즉시 저장 후 배치 파이프라인으로 재검증할 smsId 목록 */
        private val pendingReconciliationIds = ConcurrentHashMap.newKeySet<String>()
        /** 동시 다발 수신/알림 경로에서 같은 smsId 중복 처리 방지 */
        private val inFlightSmsIds = ConcurrentHashMap.newKeySet<String>()
        /** 환불 알림/입금 알림 동시 수신 시 같은 금액 수입 저장 구간 직렬화 */
        private val incomeSemanticLocks = ConcurrentHashMap<Int, Mutex>()
        private val APP_NOTIFICATION_AMOUNT_PATTERN = Regex("""[\d,]+\h*원""")
        private val SAMSUNG_APPROVAL = Regex("""^삼성(?:가족)?[\d*]+승인""")
        private val APP_NOTIFICATION_BLOCK_KEYWORDS = listOf(
            "인증", "otp", "본인확인", "비밀번호", "광고", "이벤트", "혜택",
            "청구서", "명세서", "결제예정", "출금예정", "납입일", "납입예정",
            "납부일", "납부예정"
        )
        private val APP_NOTIFICATION_TRANSACTION_HINTS = listOf(
            "결제", "승인", "출금", "사용", "이용", "입금", "송금", "이체", "취소", "환불"
        )
        fun snapshotPendingReconciliationIds(): Set<String> = pendingReconciliationIds.toSet()

        fun clearPendingReconciliationIds(smsIds: Collection<String>) {
            smsIds.forEach { pendingReconciliationIds.remove(it) }
        }

        private fun tryAcquireInFlight(smsId: String): Boolean = inFlightSmsIds.add(smsId)

        private fun releaseInFlight(smsId: String) {
            inFlightSmsIds.remove(smsId)
        }

        private fun incomeSemanticLockFor(amount: Int): Mutex {
            return incomeSemanticLocks.getOrPut(amount) { Mutex() }
        }

        private fun markPendingReconciliation(
            smsId: String,
            needsReconciliation: Boolean = true
        ) {
            lastInstantSaveTime = System.currentTimeMillis()
            if (needsReconciliation) {
                pendingReconciliationIds.add(smsId)
            }
        }
    }

    /** 즉시 처리 결과 */
    sealed interface Result {
        data class Expense(val entity: ExpenseEntity) : Result
        data class Income(val entity: IncomeEntity) : Result
        /** 금융 후보지만 로컬 규칙으로 추출하지 못해 배치 파이프라인이 필요하다. */
        data object Deferred : Result
        data object Skipped : Result
        data class Error(val message: String) : Result
    }

    /** 수신함 저장 시각을 키로 사용하던 버전의 거래와 삭제 기록을 존중한다. */
    internal suspend fun alreadyHandled(id: String): Boolean =
        DeletedSmsTracker.isDeleted(id) || expenseRepository.existsBySmsId(id) || incomeRepository.existsBySmsId(id)

    /**
     * 단일 SMS를 즉시 파싱 → DB 저장 → 알림 표시.
     *
     * BroadcastReceiver의 goAsync() 범위 내에서 호출.
     * 전체 처리 시간 ~50-100ms.
     *
     * @param address 발신번호 (원본)
     * @param body SMS 본문
     * @param timestampMillis SMS 수신 시각 (밀리초)
     */
    suspend fun processAndSave(
        address: String,
        body: String,
        timestampMillis: Long,
        showUserNotification: Boolean = true,
        reviewedPayment: SmsParseResult? = null
    ): Result {
        // 1. 개인번호와 사용자가 차단한 발신자는 즉시 저장·재처리 예약 전에 제외한다.
        if (SmsFilter.shouldSkipBySender(address, body, blockedSenders.getBlockedAddressSet())) {
            return Result.Skipped
        }

        // 2. 사전 필터 (비결제 키워드)
        if (preFilter.isObviouslyNonPayment(body)) {
            return Result.Skipped
        }

        // 3. 구조 필터 (길이, 금액 패턴 등)
        if (preFilter.lacksPaymentRequirements(body)) {
            return Result.Skipped
        }

        // 4. 사용자 제외 키워드 체크
        val exclusionKeywords = smsExclusionRepository.getAllKeywordStrings()
        if (exclusionKeywords.isNotEmpty()) {
            val bodyLower = body.lowercase()
            if (exclusionKeywords.any { bodyLower.contains(it) }) {
                return Result.Skipped
            }
        }

        // 5. 사용자 삭제 블랙리스트 체크
        val smsId = generateSmsId(address, body, timestampMillis)
        if (DeletedSmsTracker.isDeleted(smsId)) {
            return Result.Skipped
        }

        if (!tryAcquireInFlight(smsId)) {
            MoneyTalkLogger.i("[InstantSMS] in-flight 중복 스킵: ${smsId.take(30)}")
            return Result.Skipped
        }

        return try {
            // 6. 수입/지출 분류
            val (smsType, _) = incomeFilter.classify(body, address)

            when (smsType) {
                SmsType.PAYMENT -> processExpense(
                    address = address,
                    body = body,
                    timestamp = timestampMillis,
                    smsId = smsId,
                    showUserNotification = showUserNotification,
                    reviewedPayment = reviewedPayment
                )
                SmsType.INCOME -> processIncome(
                    address = address,
                    body = body,
                    timestamp = timestampMillis,
                    smsId = smsId,
                    showUserNotification = showUserNotification
                )
                SmsType.SKIP -> Result.Skipped
            }
        } finally {
            releaseInFlight(smsId)
        }
    }

    /**
     * SMS provider row가 없는 금융 앱 알림을 즉시 파싱 → DB 저장 → 알림 표시.
     *
     * 알림 앱 패키지를 sender처럼 사용하되 010/070 발신번호 필터는 적용하지 않는다.
     */
    suspend fun processAppNotificationAndSave(
        packageName: String,
        appLabel: String,
        body: String,
        timestampMillis: Long,
        showUserNotification: Boolean = true
    ): Result {
        val address = buildAppNotificationAddress(packageName)

        if (isObviouslyNonPaymentAppNotification(body)) {
            return Result.Skipped
        }

        if (lacksAppNotificationRequirements(body)) {
            return Result.Skipped
        }

        val exclusionKeywords = smsExclusionRepository.getAllKeywordStrings()
        if (exclusionKeywords.isNotEmpty()) {
            val bodyLower = body.lowercase()
            if (exclusionKeywords.any { bodyLower.contains(it) }) {
                return Result.Skipped
            }
        }

        val smsId = generateSmsId(address, body, timestampMillis)
        if (DeletedSmsTracker.isDeleted(smsId)) {
            return Result.Skipped
        }

        if (!tryAcquireInFlight(smsId)) {
            MoneyTalkLogger.i("[InstantAppNoti] in-flight 중복 스킵: ${smsId.take(30)}")
            return Result.Skipped
        }

        return try {
            when (classifyAppNotification(body)) {
                SmsType.PAYMENT -> processAppNotificationExpense(
                    address = address,
                    packageName = packageName,
                    appLabel = appLabel,
                    body = body,
                    timestamp = timestampMillis,
                    smsId = smsId,
                    showUserNotification = showUserNotification
                )
                SmsType.INCOME -> processIncome(
                    address = address,
                    body = body,
                    timestamp = timestampMillis,
                    smsId = smsId,
                    showUserNotification = showUserNotification,
                    needsReconciliation = false
                )
                SmsType.SKIP -> Result.Skipped
            }
        } finally {
            releaseInFlight(smsId)
        }
    }

    private suspend fun processExpense(
        address: String,
        body: String,
        timestamp: Long,
        smsId: String,
        showUserNotification: Boolean,
        reviewedPayment: SmsParseResult?
    ): Result {
        // Dedup 체크
        if (expenseRepository.existsBySmsId(smsId)) {
            return Result.Skipped
        }

        // Regex 룰 매칭 (Fast Path)
        val smsInput = SmsInput(id = smsId, body = body, address = address, date = timestamp)
        val parsed = if (reviewedPayment != null) {
            reviewedPayment.takeIf { it.input.copy(providerReceivedAt = null) == smsInput } ?: return Result.Skipped
        } else {
            regexRuleMatcher.matchPaymentCandidates(listOf(smsInput)).matched.firstOrNull()
        }

        if (parsed == null) {
            // Regex 미매칭 → 후속 배치 동기화에서 벡터/LLM 파이프라인으로 처리
            MoneyTalkLogger.i("[InstantSMS] regex 미매칭, 후속 배치 동기화 대기: ${smsId.take(30)}")
            return Result.Deferred
        }

        // 로컬 카테고리 분류
        val category = if (parsed.analysis.category.isNotBlank() &&
            parsed.analysis.category != "미분류" &&
            parsed.analysis.category != "기타"
        ) {
            parsed.analysis.category
        } else {
            SmsParser.inferCategory(parsed.analysis.storeName, body)
        }

        val normalizedCard = CardNameNormalizer.normalizeWithFallback(
            parsed.analysis.cardName, body
        )

        var entity = ExpenseEntity(
            amount = parsed.analysis.amount,
            storeName = parsed.analysis.storeName,
            category = category,
            cardName = normalizedCard,
            dateTime = DateUtils.parseDateTime(parsed.analysis.dateTime),
            originalSms = body,
            smsId = smsId,
            senderAddress = SmsFilter.normalizeAddress(address)
        )

        entity = applyStoreRules(entity)
        val saveResult = expenseRepository.insertIngested(entity)
        if (saveResult == ExpenseIngestionResult.Skipped) return Result.Skipped
        markPendingReconciliation(smsId)
        MoneyTalkLogger.i("[InstantSMS] 지출 저장: ${entity.storeName} ${entity.amount}원 [${entity.category}]")

        if (showUserNotification && saveResult is ExpenseIngestionResult.Inserted) {
            notifyInsertedExpense(entity, saveResult.expenseId, timestamp)
        }

        return Result.Expense(entity.copy(id = when (saveResult) {
            is ExpenseIngestionResult.Inserted -> saveResult.expenseId
            is ExpenseIngestionResult.Updated -> saveResult.expenseId
            ExpenseIngestionResult.Skipped -> return Result.Skipped
        }))
    }

    /** 카드사 안내를 그대로 전달한 푸시는 문자와 같은 상호·승인시각을 사용한다. 저장 출처는 원래 앱이다. */
    private suspend fun matchForwardedPayment(input: SmsInput): SmsParseResult? {
        val ruleSender = forwardedSender(input.body) ?: return null
        // 발신번호는 읽기 전용 규칙 선택에만 쓰고 실제 문자 규칙의 성공·실패 기록을 변경하지 않는다.
        return regexRuleMatcher.previewPaymentCandidates(listOf(input.copy(address = ruleSender)))
            .matched.firstOrNull()
    }

    private fun forwardedSender(message: String): String? {
        val body = message.trimStart().removePrefix("[Web발신]").trimStart()
        return when {
            body.startsWith("KB국민체크") || body.startsWith("KB국민카드") -> "15881688"
            body.startsWith("신한카드(") -> "15447200"
            SAMSUNG_APPROVAL.containsMatchIn(body) -> "15888900"
            body.startsWith("● 우리카드 이용안내") || body.startsWith("우리카드(") -> "15889955"
            body.startsWith("스마일카드승인") -> "15220080"
            body.startsWith("[KB]") -> "16449999"
            body.startsWith("[카카오뱅크]") -> "15993333"
            body.startsWith("[우리]") || body.startsWith("[우리은행]") -> "15885000"
            body.startsWith("[신한]") || body.startsWith("[신한은행]") -> "15998000"
            body.startsWith("[토스뱅크]") -> SmsFilter.TOSS_BANK_SENDER
            else -> null
        }
    }

    private suspend fun processAppNotificationExpense(
        address: String,
        packageName: String,
        appLabel: String,
        body: String,
        timestamp: Long,
        smsId: String,
        showUserNotification: Boolean
    ): Result {
        if (expenseRepository.existsBySmsId(smsId)) {
            return Result.Skipped
        }

        val smsInput = SmsInput(id = smsId, body = body, address = address, date = timestamp)
        val matchResult = regexRuleMatcher.matchPaymentCandidates(listOf(smsInput))
        val regexParsed = matchResult.matched.firstOrNull() ?: matchForwardedPayment(smsInput)

        val baseEntity = if (regexParsed != null) {
            val category = if (regexParsed.analysis.category.isNotBlank() &&
                regexParsed.analysis.category != "미분류" &&
                regexParsed.analysis.category != "기타"
            ) {
                regexParsed.analysis.category
            } else {
                SmsParser.inferCategory(regexParsed.analysis.storeName, body)
            }

            ExpenseEntity(
                amount = regexParsed.analysis.amount,
                storeName = regexParsed.analysis.storeName,
                category = category,
                cardName = CardNameNormalizer.normalizeWithFallback(
                    regexParsed.analysis.cardName.ifBlank { appLabel },
                    body
                ),
                dateTime = DateUtils.parseDateTime(regexParsed.analysis.dateTime),
                originalSms = body,
                smsId = smsId,
                senderAddress = SmsFilter.normalizeAddress(address)
            )
        } else {
            val candidate = AppNotificationTransactionParser.parseExpense(
                body = body,
                appLabel = appLabel,
                packageName = packageName
            ) ?: return Result.Skipped

            ExpenseEntity(
                amount = candidate.amount,
                storeName = candidate.storeName,
                category = candidate.category,
                cardName = CardNameNormalizer.normalizeWithFallback(candidate.cardName, body),
                dateTime = timestamp,
                originalSms = body,
                smsId = smsId,
                senderAddress = SmsFilter.normalizeAddress(address)
            )
        }

        val entity = applyStoreRules(baseEntity)
        val saveResult = expenseRepository.insertIngested(entity)
        if (saveResult == ExpenseIngestionResult.Skipped) {
            MoneyTalkLogger.i(
                "[InstantAppNoti] 교차 소스 중복 스킵: " +
                    "${entity.amount}원"
            )
            return Result.Skipped
        }

        markPendingReconciliation(smsId, needsReconciliation = false)
        MoneyTalkLogger.i(
            "[InstantAppNoti] 지출 저장: " +
                "${entity.storeName} ${entity.amount}원 [${entity.category}]"
        )

        if (showUserNotification && saveResult is ExpenseIngestionResult.Inserted) {
            notifyInsertedExpense(entity, saveResult.expenseId, timestamp)
        }

        return Result.Expense(entity.copy(id = when (saveResult) {
            is ExpenseIngestionResult.Inserted -> saveResult.expenseId
            is ExpenseIngestionResult.Updated -> saveResult.expenseId
            ExpenseIngestionResult.Skipped -> return Result.Skipped
        }))
    }

    private suspend fun notifyInsertedExpense(entity: ExpenseEntity, id: Long, receivedAt: Long) {
        val displayed = spendingAlerts.get().showIfEligible(id, receivedAt)
        if (shouldShowExpenseNotification(entity)) {
            notificationManager.showExpenseNotification(id, entity.amount, entity.storeName, quiet = displayed)
            // 상단 알림 조건을 조회하는 동안 사용자가 전면 창을 먼저 닫았을 수도 있다.
            if (displayed && id !in settingsDataStore.spendingAlerts.waitingIds()) {
                notificationManager.cancelTransactionNotification(TransactionTarget.Expense(id))
            }
        }
    }

    private suspend fun shouldShowExpenseNotification(entity: ExpenseEntity): Boolean {
        if (!settingsDataStore.isNotificationEnabled()) return false

        val excludedCardNames = ownedCardRepository.getExcludedCardNames()
        if (CardVisibilityFilter.shouldShowExpenseNotification(entity.cardName, excludedCardNames)) {
            return true
        }

        MoneyTalkLogger.i(
            "[InstantSMS] 제외 카드 지출 알림 스킵: " +
                "${entity.cardName} ${entity.storeName} ${entity.amount}원"
        )
        return false
    }

    private suspend fun processIncome(
        address: String,
        body: String,
        timestamp: Long,
        smsId: String,
        showUserNotification: Boolean,
        needsReconciliation: Boolean = true
    ): Result {
        // Dedup 체크
        if (incomeRepository.existsBySmsId(smsId)) {
            return Result.Skipped
        }

        val amount = SmsIncomeParser.extractIncomeAmount(body)
        if (amount <= 0) return Result.Skipped

        val incomeType = SmsIncomeParser.extractIncomeType(body)
        val source = SmsIncomeParser.extractIncomeSource(body)
        val dateTimeStr = SmsIncomeParser.extractDateTime(body, timestamp)
        val category = mapIncomeTypeToCategory(incomeType)

        val entity = IncomeEntity(
            smsId = smsId,
            amount = amount,
            type = incomeType,
            source = source,
            description = if (source.isNotBlank()) "${source}에서 $incomeType" else incomeType,
            isRecurring = incomeType == "급여",
            dateTime = DateUtils.parseDateTime(dateTimeStr),
            originalSms = body,
            senderAddress = SmsFilter.normalizeAddress(address),
            category = category
        )

        return incomeSemanticLockFor(entity.amount).withLock {
            processIncomeEntity(
                entity = entity,
                smsId = smsId,
                showUserNotification = showUserNotification,
                needsReconciliation = needsReconciliation
            )
        }
    }

    private suspend fun processIncomeEntity(
        entity: IncomeEntity,
        smsId: String,
        showUserNotification: Boolean,
        needsReconciliation: Boolean
    ): Result {
        val restoredDuplicate = findRestoredIncomeDuplicate(entity)
        val duplicate = findSemanticDuplicateRefundIncome(entity)
        if (DeletedSmsTracker.isDeleted(smsId)) return Result.Skipped
        val replacedRefundNotice = if (
            duplicate != null &&
            RefundIncomeSemanticDedupe.shouldPreferCandidate(entity, duplicate)
        ) {
            DeletedSmsTracker.linkSameTransaction(smsId, duplicate.smsId)
            true
        } else if (duplicate != null && restoredDuplicate == null) {
            if (entity.type == "환불" && duplicate.type == "입금") {
                incomeRepository.markRefundDeposit(duplicate.id)
            }
            DeletedSmsTracker.linkSameTransaction(smsId, duplicate.smsId)
            MoneyTalkLogger.i(
                "[InstantSMS] 환불 수입 중복 스킵: " +
                    "${entity.amount}원 existing=${duplicate.id}"
            )
            return Result.Skipped
        } else {
            false
        }

        // 알림은 수입 행 ID를 가리키므로 환불 안내를 정본으로 교체해도 ID를 유지한다.
        val retainedIncome = restoredDuplicate ?: duplicate?.takeIf { replacedRefundNotice }
        val canonical = RefundIncomeSemanticDedupe.retainRefundType(entity, duplicate ?: retainedIncome)
        val entityToInsert = retainedIncome?.let { existing ->
            canonical.copy(
                id = existing.id,
                memo = existing.memo,
                recurringDay = existing.recurringDay,
                createdAt = existing.createdAt
            )
        } ?: canonical

        val savedIncomeId = if (replacedRefundNotice && duplicate != null &&
            duplicate.id > 0L && duplicate.id != entityToInsert.id
        ) {
            incomeRepository.reconcileIngested(entityToInsert, duplicate.id)
        } else {
            incomeRepository.insertIngested(entityToInsert)
        } ?: return Result.Skipped
        markPendingReconciliation(smsId, needsReconciliation = needsReconciliation)
        MoneyTalkLogger.i(
            "[InstantSMS] 수입 저장: " +
                "${entityToInsert.source} ${entityToInsert.amount}원 [${entityToInsert.category}]"
        )

        // 알림 (설정에서 활성화된 경우만)
        if (
            showUserNotification &&
            restoredDuplicate == null &&
            !replacedRefundNotice &&
            settingsDataStore.isNotificationEnabled()
        ) {
            notificationManager.showIncomeNotification(
                incomeId = savedIncomeId,
                amount = entityToInsert.amount,
                source = entityToInsert.source,
                incomeType = entityToInsert.type
            )
        }

        return Result.Income(entityToInsert.copy(id = savedIncomeId))
    }

    private suspend fun findRestoredIncomeDuplicate(entity: IncomeEntity): IncomeEntity? {
        val originalSms = entity.originalSms?.takeIf { it.isNotBlank() } ?: return null
        val senderAddress = SmsFilter.normalizeAddress(entity.senderAddress)
            .takeIf { it.isNotBlank() } ?: return null
        return incomeRepository.getIncomesByDateRangeOnce(entity.dateTime, entity.dateTime)
            .firstOrNull { existing ->
                existing.smsId.isNullOrBlank() &&
                    existing.amount == entity.amount &&
                    existing.dateTime == entity.dateTime &&
                    SmsFilter.normalizeAddress(existing.senderAddress) == senderAddress &&
                    existing.originalSms == originalSms
            }
    }

    private suspend fun findSemanticDuplicateRefundIncome(entity: IncomeEntity): IncomeEntity? {
        val start = maxOf(
            0L,
            entity.dateTime - RefundIncomeSemanticDedupe.DEFAULT_WINDOW_MS
        )
        val end = entity.dateTime + RefundIncomeSemanticDedupe.DEFAULT_WINDOW_MS
        return incomeRepository.getIncomesByDateRangeOnce(start, end)
            .firstOrNull { existing ->
                RefundIncomeSemanticDedupe.isPotentialDuplicate(entity, existing)
            }
    }

    /** StoreRule 적용 (카테고리 + 고정지출 + 통계 제외) */
    private suspend fun applyStoreRules(entity: ExpenseEntity): ExpenseEntity {
        val matchedRule = storeRuleRepository.findMatchingRule(entity.storeName)
        val category = matchedRule?.category
            ?: categoryRepository.getCategoryByStoreName(entity.storeName)
            ?: entity.category
        val updated = matchedRule?.let { rule ->
            entity.copy(
                category = category,
                isFixed = if (supportsFixedExpense(entity)) {
                    rule.isFixed ?: entity.isFixed
                } else {
                    entity.isFixed
                },
                isExcludedFromStats = rule.isExcludedFromStats ?: entity.isExcludedFromStats
            )
        } ?: entity.copy(category = category)

        return updated.copy(
            isExcludedFromStats = matchedRule?.isExcludedFromStats
                ?: StatsExclusionClassifier.shouldExcludeExpense(updated)
        ).withIngestedTransferDirection()
    }

    /** 수입 type → category 초기 매핑 (MainViewModel.mapIncomeTypeToCategory와 동일) */
    private fun mapIncomeTypeToCategory(type: String): String {
        return when (type) {
            "급여" -> "급여"
            "보너스" -> "상여금"
            "정산" -> "더치페이"
            else -> "미분류"
        }
    }

    /** SmsReaderV2.generateSmsId()와 동일한 형식으로 smsId 생성 (address 정규화 필수) */
    private fun generateSmsId(address: String, body: String, date: Long): String {
        return SmsInput.key(address, body, date)
    }

    private fun buildAppNotificationAddress(packageName: String): String {
        return "app:$packageName"
    }

    private fun lacksAppNotificationRequirements(body: String): Boolean {
        if (body.length < 8) return true
        if (!APP_NOTIFICATION_AMOUNT_PATTERN.containsMatchIn(body) && PaymentAmountPolicy.confirmedWon(body) == null) {
            // 단위가 생략된 은행 영수증은 전용 출금 규칙까지 일치해야 한다.
            return !body.contains("출금") || forwardedSender(body) == null ||
                (!body.contains("잔액") && !body.contains("잔고")) || classifyAppNotification(body) != SmsType.PAYMENT
        }
        return APP_NOTIFICATION_TRANSACTION_HINTS.none { body.contains(it, ignoreCase = true) } &&
            TransactionMessagePolicy.transferType(body) == null
    }

    private fun isObviouslyNonPaymentAppNotification(body: String): Boolean {
        val lowerBody = body.lowercase()
        return AppNotificationTransactionParser.isNonTransactionNotice(body) ||
            APP_NOTIFICATION_BLOCK_KEYWORDS.any { lowerBody.contains(it) }
    }

    private fun classifyAppNotification(body: String): SmsType {
        return AppNotificationTypeClassifier.classify(body)
    }

    private fun supportsFixedExpense(entity: ExpenseEntity): Boolean {
        return entity.transactionType == "EXPENSE" ||
            entity.transactionType == "TRANSFER"
    }
}

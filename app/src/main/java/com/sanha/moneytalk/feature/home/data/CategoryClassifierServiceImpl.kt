package com.sanha.moneytalk.feature.home.data

import com.sanha.moneytalk.core.util.MoneyTalkLogger

import com.sanha.moneytalk.core.model.Category
import com.sanha.moneytalk.core.model.IncomeCategoryMapper
import com.sanha.moneytalk.core.model.TransferDirection
import com.sanha.moneytalk.core.sms.SmsParser
import com.sanha.moneytalk.core.util.StoreNameGrouper
import com.sanha.moneytalk.core.util.StoreNameNormalizer
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 카테고리 분류 서비스 구현체 (4-Tier 하이브리드)
 *
 * 가게명을 카테고리로 분류하는 4단계 파이프라인:
 *
 * ```
 * Tier 1:   Room DB 정확 매핑 (CategoryMappingEntity) → 즉시 반환 (비용 0)
 * Tier 1.5: 가게명 벡터 비교 (개인용은 키워드 적용 후 별도 3-large 캐시 사용)
 * Tier 2:   SmsParser 로컬 키워드 (250+ 키워드)       → 즉시 반환 (비용 0)
 * Tier 3:   그룹 대표 원격 분류 (개인용 Luna / 배포용 Gemini)
 * ```
 *
 * 자가 학습 피드백 루프:
 * - 사용자가 카테고리를 수동 수정하면 벡터 DB에 저장 + 유사 가게에 전파
 * - 대량 그룹핑에서 계산한 벡터는 유사 가게 조회에 재사용
 * - 벡터 매칭 성공 시 Room에도 정확 매핑 저장 (캐시 프로모션: Tier 1.5 → Tier 1)
 *
 * @see CategoryClassifierService
 * @see StoreEmbeddingRepository 벡터 유사도 검색/캐싱 담당
 * @see StoreNameGrouper 시맨틱 그룹핑으로 Gemini 호출 최적화
 */
@Singleton
class CategoryClassifierServiceImpl @Inject constructor(
    private val categoryRepository: CategoryRepository,
    private val geminiRepository: GeminiCategoryRepository,
    private val expenseRepository: ExpenseRepository,
    private val incomeRepository: IncomeRepository,
    private val storeEmbeddingRepository: StoreEmbeddingRepository,
    private val storeNameGrouper: StoreNameGrouper,
    private val categoryReferenceProvider: com.sanha.moneytalk.core.util.CategoryReferenceProvider,
    private val storeRuleRepository: StoreRuleRepository,
    private val personalStores: PersonalStoreIndex? = null
) : CategoryClassifierService {
    // 동의 변경을 다음 작업에 즉시 반영하고, 배치 내에서는 선택한 제공자의 출처를 유지한다.
    private val personalIndex get() = personalStores?.takeIf { it.enabled }

    companion object {
        private const val SEMANTIC_GROUPING_MIN_STORE_COUNT = 120

        /** 마스킹된 한국 이름 패턴: "하*현", "김**", "이*수" 등 */
        private val MASKED_NAME_PATTERN = Regex("^[가-힣][*]+[가-힣]?$")

        /** 이체 키워드 */
        private val TRANSFER_KEYWORDS = listOf("이체", "송금", "자동이체", "내계좌", "계좌출금")
        private val TRANSFER_KEYWORDS_COMPARISON =
            TRANSFER_KEYWORDS.map { StoreNameNormalizer.normalizeForComparison(it) }

        /** 2글자 한글이지만 가게명인 예외 목록 */
        private val PERSON_NAME_EXCEPTIONS = setOf(
            "쿠팡", "배민", "카카오", "네이버", "토스", "당근",
            "요기요", "야놀자", "무신사", "다이소", "올리브",
            "스벅", "이마트", "롯데", "현대", "삼성",
            "신세계", "홈플", "마켓", "위메프", "티몬",
            "오늘의", "오아시스", "컬리", "번개", "중고나라"
        )
        private val PERSON_NAME_EXCEPTIONS_COMPARISON =
            PERSON_NAME_EXCEPTIONS.mapTo(mutableSetOf()) {
                StoreNameNormalizer.normalizeForComparison(it)
            }

        /** 이체 패턴 감지 (마스킹된 인명 또는 이체 키워드) */
        fun isTransferPattern(storeName: String): Boolean {
            val trimmed = storeName.trim()
            val comparisonName = StoreNameNormalizer.normalizeForComparison(trimmed)

            // 마스킹된 이름 패턴 (하*현, 김**, 이*수)
            if (MASKED_NAME_PATTERN.matches(trimmed)) return true

            // 이체 키워드 포함
            if (TRANSFER_KEYWORDS_COMPARISON.any { comparisonName.contains(it) }) {
                return true
            }

            return false
        }

        private fun isPersonNameException(storeName: String): Boolean {
            return StoreNameNormalizer.normalizeForComparison(storeName) in
                PERSON_NAME_EXCEPTIONS_COMPARISON
        }

        /** 수입 type 기반 사전 분류 */
        private val INCOME_PRE_CLASSIFY = IncomeCategoryMapper.preClassifyMap()

        /**
         * Gemini 호출 전 로컬 룰로 사전 분류 가능한 패턴
         * SmsParser.inferCategory가 놓치는 가게명 패턴을 보완
         */
        private val PRE_CLASSIFY_RULES: List<Pair<List<String>, String>> = listOf(
            // 보험사 (SmsParser는 "보험"/"보험료" 키워드만 있어서 사명을 놓침)
            listOf(
                "삼성화재", "삼성생명", "메리츠화재", "메리츠생명",
                "현대해상", "DB손해", "DB생명", "KB손해", "KB생명",
                "한화손해", "한화생명", "라이나생명", "교보생명",
                "흥국생명", "미래에셋생명", "동양생명", "신한생명",
                "하나생명", "롯데손해", "NH생명", "농협생명",
                "AIA", "처브", "화재보험", "생명보험", "손해보험"
            ) to "보험",
            // 구독 서비스 (영문 패턴)
            listOf(
                "GOOGLE*", "APPLE.COM", "SPOTIFY", "NETFLIX",
                "YOUTUBE", "DISNEY+", "AMAZON", "CHATGPT",
                "OPENAI", "NOTION", "GITHUB", "FIGMA",
                "ADOBE", "CANVA", "DROPBOX", "ICLOUD",
                "구글플레이"
            ) to "구독",
            // 배달앱은 식비 하위 카테고리로 별도 분류
            listOf(
                "우아한형제들", "배달의민족", "배달의 민족", "배민",
                "요기요", "쿠팡이츠", "쿠팡 이츠", "위메프오",
                "땡겨요", "먹깨비", "배달특급"
            ) to Category.DELIVERY.displayName,
            // 식음료 브랜드/상호 보강 (가맹점명이 잘려 들어오는 케이스 포함)
            listOf(
                "KFC", "노브랜드", "GS수퍼",
                "한솥", "도시락", "만두", "푸드", "수산", "오마뎅",
                "김치찜", "카츠", "누룽지", "콘타이", "국민상회",
                "정찬쿡", "쉐프", "프레시", "반찬", "식당",
                "에프앤비", "F&B", "테이스터스", "갓포", "뭉티"
            ) to "식비",
            // 카페/베이커리 보강
            listOf(
                "더치앤빈", "바나프레소", "파리크라상", "베이커리",
                "꽈배기", "꽈백", "고망고", "디저트", "제과", "빵"
            ) to "카페/간식",
            // 병원명이 짧게 잘려서 "병원/의원" 키워드가 누락되는 케이스 보강
            listOf(
                "소아청소년", "소아청소", "이비인후", "성모이비인후",
                "키즈소아", "치과의", "피부과의"
            ) to "의료/건강",
            // 패션/쇼핑 브랜드 보강
            listOf(
                "탑텐", "BYC", "신세계백", "백화점", "모다아울렛", "아울렛"
            ) to "패션/쇼핑",
            // 뷰티/미용 상호 보강
            listOf(
                "살롱", "블링", "헤어샵", "네일샵"
            ) to "뷰티/미용",
            // 육아/완구 보강
            listOf(
                "토이즈", "장난감", "키즈카페"
            ) to "자녀/육아",
            // 공과금/통신 보강
            listOf(
                "예스코", "SK인텔릭스", "도시가스"
            ) to "주거/통신",
            // 금융기관/결제성 금융 상호 보강
            listOf(
                "게이트뱅크"
            ) to "금융",
            // 결제대행/PG사 → 기타 (결제 주체가 아님)
            listOf(
                "KICC", "KCP", "NICE페이", "NICE정보", "이니시스",
                "다날", "토스페이먼츠", "NHN페이코", "페이먼츠",
                "PAYCO", "INICIS", "이지페이", "코페이", "키오스크"
            ) to "기타",
            // 카드사/은행 알림 노이즈 → 기타
            listOf(
                "카드승인", "입출통지", "잔액통보", "이용내역",
                "자동납부", "CMS출금", "카드결제", "효성에프엠에스",
                "에프엠에스", "FMS", "엘지씨엔에스", "CNS"
            ) to "기타"
        )

        /** 사전 컴파일된 비교용 룰 */
        private val PRE_CLASSIFY_RULES_COMPARISON: List<Pair<List<String>, String>> =
            PRE_CLASSIFY_RULES.map { (keywords, category) ->
                keywords.map { StoreNameNormalizer.normalizeForComparison(it) } to category
            }
    }

    // ===== 인메모리 캐시 (동기화 성능 최적화) =====
    @Volatile
    private var categoryCache: ExpenseCategoryLookup? = null
    private val pendingMappings = mutableListOf<Triple<String, String, String>>()

    /**
     * 인메모리 캐시 초기화 (동기화 전 1회 호출)
     * 모든 카테고리 매핑을 메모리에 로드하여 동기화 루프 중 DB 쿼리/API 호출을 제거합니다.
     */
    override suspend fun initCategoryCache() {
        categoryCache = ExpenseCategoryLookup(categoryRepository.getAllMappingsOnce())
    }

    /** 인메모리 캐시 해제 */
    override fun clearCategoryCache() {
        categoryCache = null
    }

    /** 대기 중인 매핑을 Room에 일괄 저장 */
    override suspend fun flushPendingMappings() {
        if (pendingMappings.isEmpty()) return
        val mappings = pendingMappings.map { (store, category, _) -> store to category }
        val source = pendingMappings.firstOrNull()?.third ?: "local"
        categoryRepository.saveMappings(mappings, source)
        pendingMappings.clear()
    }

    /**
     * 가게명으로 카테고리 조회 (4-Tier)
     *
     * 캐시 모드 활성화 시: Tier 1(캐시) + Tier 2(키워드)만 사용 (DB/API 호출 0회)
     * 일반 모드: Tier 1(Room) → Tier 1.5(벡터) → Tier 2(키워드)
     *
     * @param storeName 가게명
     * @param originalSms 원본 SMS (키워드 매칭 보조 정보)
     * @return 분류된 카테고리
     */
    override suspend fun getCategory(storeName: String, originalSms: String, parsedCategory: String?): String {
        val fallback = parsedCategory?.takeIf {
            ExpenseCategoryLookup.isUsable(it) && it != Category.ETC.displayName
        }
        // 캐시 모드: DB/API 호출 없이 인메모리에서 분류 (동기화 성능 최적화)
        val cache = categoryCache
        if (cache != null) {
            cache[storeName]?.let { return it }
            if (fallback != null) return fallback
            val localCategory = SmsParser.inferCategory(storeName, originalSms)
            if (storeName.isNotBlank() && ExpenseCategoryLookup.isUsable(localCategory)) {
                cache.remember(storeName, localCategory)
                pendingMappings.add(Triple(storeName, localCategory, "local"))
            }
            return localCategory
        }

        // ===== 일반 모드 (개별 조회) =====
        // Tier 0: StoreRule 매칭 (사용자 정의 규칙, 최우선)
        storeRuleRepository.findMatchingRule(storeName)?.category?.let {
            return it
        }

        // Tier 1: Room DB에서 저장된 매핑 확인 (비용 0)
        categoryRepository.getCategoryByStoreName(storeName)?.let {
            return it
        }
        if (fallback != null) return fallback

        // 단건 조회는 기존 매핑과 키워드 이후 디스크 캐시만 확인한다.
        val index = personalIndex
        if (index != null) {
            val local = SmsParser.inferCategory(storeName, originalSms)
            if (ExpenseCategoryLookup.isUsable(local)) {
                categoryRepository.saveMapping(storeName, local, "local")
                return local
            }
            val matched = index.match(listOf(storeName), allowRemote = false)[storeName]
                ?: return Category.UNCLASSIFIED.displayName
            categoryRepository.saveMapping(storeName, matched, "vector")
            return matched
        }

        // Tier 1.5: 기기에서 계산한 벡터로 1.5a + 1.5b 처리
        try {
            // 임베딩 벡터를 1회만 생성하여 Tier 1.5a/b 모두에서 재사용
            val queryVector = storeEmbeddingRepository.generateEmbeddingVector(storeName)
            if (queryVector != null) {
                // Tier 1.5a: 개별 최고 매칭 (유사도 ≥ 0.92)
                val vectorMatch =
                    storeEmbeddingRepository.findCategoryByStoreName(storeName, queryVector)
                if (vectorMatch != null) {
                    val matchedCategory = vectorMatch.storeEmbedding.category

                    // 캐시 프로모션: 벡터 매칭 결과를 Room에도 저장 → 다음 조회 시 Tier 1에서 즉시 반환
                    categoryRepository.saveMapping(storeName, matchedCategory, "vector")

                    return matchedCategory
                }

                // Tier 1.5b: 그룹 기반 매칭 (유사도 ≥ 0.88, 다수결)
                val groupResult =
                    storeEmbeddingRepository.findCategoryByGroup(storeName, queryVector)
                if (groupResult != null) {
                    val (groupCategory, _) = groupResult

                    // 캐시 프로모션: 그룹 매칭 결과도 Room에 저장
                    categoryRepository.saveMapping(storeName, groupCategory, "vector")

                    return groupCategory
                }
            }
        } catch (e: Exception) {
            MoneyTalkLogger.w("[Tier 1.5] 벡터 검색 실패 (무시): ${e.message}")
        }

        // Tier 2: SmsParser의 로컬 키워드 매칭 (비용 0)
        val localCategory = SmsParser.inferCategory(storeName, originalSms)
        if (localCategory != "미분류") {
            // 로컬 매칭 결과를 Room에 저장
            categoryRepository.saveMapping(storeName, localCategory, "local")
            return localCategory
        }

        // Tier 3 대기: 미분류로 반환 (Gemini 분류는 배치로 별도 처리)
        return "미분류"
    }

    /**
     * 로컬 룰 기반 사전 분류 (Gemini 호출 없이 분류 가능한 가게명 분리)
     *
     * @param storeNames 분류 대상 가게명 목록
     * @return Pair(룰로 분류된 맵, Gemini로 보낼 남은 가게명 목록)
     */
    private fun preClassifyByRules(storeNames: List<String>): Pair<Map<String, String>, List<String>> {
        val classified = mutableMapOf<String, String>()
        val remaining = mutableListOf<String>()

        for (storeName in storeNames) {
            val localCategory = SmsParser.inferCategory(storeName, "")
            if (ExpenseCategoryLookup.isUsable(localCategory) && localCategory != Category.ETC.displayName) {
                classified[storeName] = localCategory
                continue
            }
            val comparisonName = StoreNameNormalizer.normalizeForComparison(storeName)
            var matched = false

            for ((keywords, category) in PRE_CLASSIFY_RULES_COMPARISON) {
                if (keywords.any { keyword -> comparisonName.contains(keyword) }) {
                    classified[storeName] = category
                    matched = true
                    break
                }
            }

            if (!matched) {
                remaining.add(storeName)
            }
        }

        return classified to remaining
    }

    /** 거래처 규칙과 이미 학습한 가게는 분류 요청과 자동 매핑 저장 대상에서 제외한다. */
    private suspend fun savedClassifications(storeNames: List<String>): Map<String, String> {
        val rules = StoreRuleRepository.buildMatchCandidates(storeRuleRepository.getAllOnce())
        val lookup = ExpenseCategoryLookup(categoryRepository.getAllMappingsOnce())
        return buildMap {
            for (storeName in storeNames) {
                val category = StoreRuleRepository.findBestMatchingRuleFromCandidates(rules, storeName)?.category
                    ?: lookup[storeName]
                if (category != null) put(storeName, category)
            }
        }
    }

    /**
     * DB INSERT 전 가게명 목록을 인메모리에서 분류
     *
     * 기존 규칙과 학습 결과를 먼저 조회하고 미해결 가게만 인메모리에서 분류합니다.
     * 분류 결과는 Room 매핑에 저장하고, 대량 분류에서 생성된 임베딩이 있을 때만 벡터 DB에도 저장합니다.
     */
    override suspend fun classifyStoreNamesInMemory(
        storeNames: List<String>,
        allowRemote: Boolean,
        onStepProgress: (suspend (step: String, current: Int, total: Int) -> Unit)?
    ): Map<String, String> {
        if (storeNames.isEmpty()) return emptyMap()

        val inputCount = storeNames.size
        val saved = savedClassifications(storeNames)
        val result = saved.toMutableMap()

        // 1. 이체 패턴 감지
        val transferNames = storeNames.filter {
            it !in saved && isTransferPattern(it) && !isPersonNameException(it)
        }
        for (name in transferNames) {
            result[name] = Category.TRANSFER_GENERAL.displayName
        }

        val remaining = storeNames.filter { it !in result }
        if (remaining.isEmpty()) {
            saveMappingsIfNeeded(
                classifications = result - saved.keys,
                originalStoreNames = storeNames,
                source = "local",
                saveEmbeddings = false
            )
            logInMemoryClassificationSummary(
                inputCount = inputCount,
                transferCount = transferNames.size,
                ruleCount = 0,
                geminiCandidateCount = 0,
                groupCount = 0,
                geminiResultCount = 0,
                apiKeySkipped = false,
                resultCount = result.size
            )
            return result
        }

        // 2. 로컬 룰 사전 분류
        onStepProgress?.invoke("기본 규칙으로 분류 중...", 0, remaining.size)
        val (ruleClassified, unresolved) = preClassifyByRules(remaining)
        result.putAll(ruleClassified)
        val localClassifications = result - saved.keys
        val index = personalIndex
        val remote = index?.classifier ?: geminiRepository
        val similar = index?.match(unresolved, allowRemote).orEmpty()
        if (similar.isNotEmpty()) {
            result.putAll(similar)
            saveMappingsIfNeeded(similar, storeNames, source = "vector", saveEmbeddings = false)
        }
        val storeNamesForGemini = unresolved.filterNot { it in similar }

        if (storeNamesForGemini.isEmpty()) {
            saveMappingsIfNeeded(
                classifications = localClassifications,
                originalStoreNames = storeNames,
                source = "local",
                saveEmbeddings = false
            )
            logInMemoryClassificationSummary(
                inputCount = inputCount,
                transferCount = transferNames.size,
                ruleCount = ruleClassified.size,
                geminiCandidateCount = 0,
                groupCount = 0,
                geminiResultCount = 0,
                apiKeySkipped = false,
                resultCount = result.size
            )
            return result
        }

        if (!allowRemote || !remote.canAttemptClassification()) {
            saveMappingsIfNeeded(
                classifications = localClassifications,
                originalStoreNames = storeNames,
                source = "local",
                saveEmbeddings = false
            )
            logInMemoryClassificationSummary(
                inputCount = inputCount,
                transferCount = transferNames.size,
                ruleCount = ruleClassified.size,
                geminiCandidateCount = storeNamesForGemini.size,
                groupCount = 0,
                geminiResultCount = 0,
                apiKeySkipped = true,
                resultCount = result.size
            )
            return result
        }

        // 3. 시맨틱 그룹핑
        onStepProgress?.invoke("비슷한 가게 묶는 중...", 0, storeNamesForGemini.size)
        val shouldUseSemanticGrouping = index == null && storeNamesForGemini.size >= SEMANTIC_GROUPING_MIN_STORE_COUNT
        val groupingResult = if (shouldUseSemanticGrouping) {
            try {
                storeNameGrouper.groupStoreNamesWithEmbeddings(storeNamesForGemini)
            } catch (e: Exception) {
                MoneyTalkLogger.w("시맨틱 그룹핑 실패, 개별 처리로 폴백: ${e.message}")
                StoreNameGrouper.StoreGroupingResult(
                    groups = storeNameGrouper.groupStoreNamesByComparisonKey(storeNamesForGemini),
                    embeddingsByStoreName = emptyMap()
                )
            }
        } else {
            StoreNameGrouper.StoreGroupingResult(
                groups = storeNameGrouper.groupStoreNamesByComparisonKey(storeNamesForGemini),
                embeddingsByStoreName = emptyMap()
            )
        }
        val groups = groupingResult.groups

        // 4. Gemini 배치 분류
        val representatives = groups.map { it.representative }
        var geminiResultCount = 0
        val geminiClassifications = mutableMapOf<String, String>()
        val canAttemptRemote = representatives.isNotEmpty() &&
            remote.canAttemptClassification()
        if (canAttemptRemote) {
            onStepProgress?.invoke("AI가 분류하는 중...", 0, representatives.size)
            val classifications = remote.classifyStoreNames(representatives)
            geminiResultCount = classifications.size

            for (group in groups) {
                val category = classifications[group.representative] ?: continue
                for (member in group.members) {
                    geminiClassifications[member] = category
                    result[member] = category
                }
            }
        }

        // 5. Room 매핑 + 벡터 DB 저장 (다음 분류 시 재사용)
        saveMappingsIfNeeded(
            classifications = localClassifications,
            originalStoreNames = storeNames,
            source = "local",
            saveEmbeddings = false
        )
        saveMappingsIfNeeded(
            classifications = geminiClassifications,
            originalStoreNames = storeNames,
            embeddingsByStoreName = groupingResult.embeddingsByStoreName,
            source = remote.mappingSource,
            saveEmbeddings = shouldUseSemanticGrouping && groupingResult.embeddingsByStoreName.isNotEmpty()
        )

        logInMemoryClassificationSummary(
            inputCount = inputCount,
            transferCount = transferNames.size,
            ruleCount = ruleClassified.size,
            geminiCandidateCount = storeNamesForGemini.size,
            groupCount = groups.size,
            geminiResultCount = geminiResultCount,
            apiKeySkipped = representatives.isNotEmpty() && !canAttemptRemote,
            resultCount = result.size
        )

        return result
    }

    private fun logInMemoryClassificationSummary(
        inputCount: Int,
        transferCount: Int,
        ruleCount: Int,
        geminiCandidateCount: Int,
        groupCount: Int,
        geminiResultCount: Int,
        apiKeySkipped: Boolean,
        resultCount: Int
    ) {
        MoneyTalkLogger.i(
            "[CategoryClassifier][inMemory] input=$inputCount, transfer=$transferCount, " +
                    "rule=$ruleCount, geminiCandidates=$geminiCandidateCount, groups=$groupCount, " +
                    "geminiResults=$geminiResultCount, apiKeySkipped=$apiKeySkipped, result=$resultCount"
        )
    }

    /** 분류 결과를 Room 매핑 + 벡터 DB에 저장 */
    private suspend fun saveMappingsIfNeeded(
        classifications: Map<String, String>,
        originalStoreNames: List<String>,
        embeddingsByStoreName: Map<String, List<Float>> = emptyMap(),
        source: String,
        saveEmbeddings: Boolean = true
    ) {
        val toSave = classifications.filter { it.key in originalStoreNames }
        if (toSave.isEmpty()) return

        val mappings = toSave.map { (store, category) -> store to category }
        categoryRepository.saveMappings(mappings, source)
        categoryCache?.let { cache ->
            toSave.forEach { (store, category) -> cache.remember(store, category) }
        }
        try {
            if (saveEmbeddings) {
                val embeddingTargets = if (embeddingsByStoreName.isEmpty()) {
                    toSave
                } else {
                    toSave.filterKeys { embeddingsByStoreName.containsKey(it) }
                }
                storeEmbeddingRepository.saveStoreEmbeddings(
                    storeCategories = embeddingTargets,
                    source = source,
                    embeddingsByStoreName = embeddingsByStoreName
                )
            }
        } catch (e: Exception) {
            MoneyTalkLogger.w("벡터 DB 캐싱 실패 (무시): ${e.message}")
        }
    }

    /**
     * 미분류("기타") 항목들을 Gemini로 일괄 분류 (시맨틱 그룹핑 최적화)
     *
     * 1. 가게명을 총 지출액 기준 내림차순 정렬 (중요도 우선)
     * 2. maxStoreCount가 설정되면 상위 N개만 처리 (나머지는 다음 라운드)
     * 3. 로컬 룰 사전 분류 → 시맨틱 그룹핑 → Gemini 배치
     * 4. 결과를 Room + 벡터 DB에 모두 저장
     *
     * @param onStepProgress 세부 진행 콜백 (단계명, 현재, 전체)
     * @param maxStoreCount 이번 라운드에서 처리할 최대 가게명 수 (null이면 전체)
     * @return 분류된 항목 수
     */
    override suspend fun classifyUnclassifiedExpenses(
        onStepProgress: (suspend (step: String, current: Int, total: Int) -> Unit)?,
        maxStoreCount: Int?
    ): Int {
        // ===== [1/6] 미분류 항목 조회 =====
        onStepProgress?.invoke("분류할 항목 확인 중...", 0, 0)
        val unclassifiedExpenses = expenseRepository.getExpensesByCategoryOnce("미분류")

        if (unclassifiedExpenses.isEmpty()) {
            return 0
        }

        // 기기에서 바로 해결 가능한 가게는 원격 분류 한도를 소모하지 않는다.
        val saved = savedClassifications(unclassifiedExpenses.map { it.storeName }.distinct())
        var resolvedCount = 0
        for ((storeName, category) in saved) {
            if (category != Category.TRANSFER_GENERAL.displayName) {
                resolvedCount += expenseRepository.classifyUnclassifiedStore(storeName, category)
            }
        }

        // ===== [1.5/6] 이체 감지 (마스킹 인명 패턴) =====
        val transferStoreNames = unclassifiedExpenses
            .filter { expense ->
                expense.transactionType == "TRANSFER" ||
                        saved[expense.storeName] == Category.TRANSFER_GENERAL.displayName ||
                        (expense.storeName !in saved && isTransferPattern(expense.storeName) &&
                                !isPersonNameException(expense.storeName))
            }
            .map { it.storeName }
            .distinct()

        if (transferStoreNames.isNotEmpty()) {
            onStepProgress?.invoke("이체 패턴 감지 중...", 0, transferStoreNames.size)
            for (storeName in transferStoreNames) {
                val updated = expenseRepository.updateTransferByStoreName(
                    storeName = storeName,
                    category = Category.TRANSFER_GENERAL.displayName,
                    transactionType = "TRANSFER",
                    transferDirection = TransferDirection.WITHDRAWAL.dbValue
                )
                resolvedCount += updated
            }
        }

        // 기존 규칙·학습 결과 또는 이체로 처리된 항목 제외
        val expensesForClassification = if (resolvedCount > 0) {
            expenseRepository.getExpensesByCategoryOnce("미분류")
        } else {
            unclassifiedExpenses
        }.filterNot { it.storeName in saved || it.transferPeerSmsId != null }

        if (expensesForClassification.isEmpty()) {
            return resolvedCount
        }

        // 가게명별 총 지출액 기준으로 정렬 (중요도 높은 것 우선 처리)
        val storeAmountMap = expensesForClassification
            .groupBy { it.storeName }
            .mapValues { (_, expenses) -> expenses.sumOf { it.amount } }

        val allStoreNames = storeAmountMap.entries
            .sortedByDescending { it.value }
            .map { it.key }

        // maxStoreCount 적용: 상위 N개만 처리
        val storeNames = if (maxStoreCount != null) {
            allStoreNames.take(maxStoreCount)
        } else {
            allStoreNames
        }


        // ===== [2/6] 로컬 룰 사전 분류 =====
        onStepProgress?.invoke("기본 규칙으로 분류 중...", 0, storeNames.size)
        val (ruleClassified, unresolved) = preClassifyByRules(storeNames)
        val index = personalIndex
        val remote = index?.classifier ?: geminiRepository
        val similar = index?.match(unresolved, allowRemote = true).orEmpty()
        val storeNamesForGemini = unresolved.filterNot { it in similar }

        // ===== [3/6] 시맨틱 그룹핑 (임베딩 + 클러스터링) =====
        onStepProgress?.invoke("비슷한 가게 묶는 중...", 0, storeNamesForGemini.size)
        val canAttemptRemote = storeNamesForGemini.isNotEmpty() && remote.canAttemptClassification()
        val shouldUseSemanticGrouping = index == null && canAttemptRemote &&
                storeNamesForGemini.size >= SEMANTIC_GROUPING_MIN_STORE_COUNT
        val groupingResult = if (shouldUseSemanticGrouping) {
            try {
                storeNameGrouper.groupStoreNamesWithEmbeddings(storeNamesForGemini)
            } catch (e: Exception) {
                MoneyTalkLogger.w("시맨틱 그룹핑 실패, 개별 처리로 폴백: ${e.message}")
                StoreNameGrouper.StoreGroupingResult(
                    groups = storeNameGrouper.groupStoreNamesByComparisonKey(storeNamesForGemini),
                    embeddingsByStoreName = emptyMap()
                )
            }
        } else {
            StoreNameGrouper.StoreGroupingResult(
                groups = storeNameGrouper.groupStoreNamesByComparisonKey(storeNamesForGemini),
                embeddingsByStoreName = emptyMap()
            )
        }
        val groups = groupingResult.groups

        val representatives = groups.map { it.representative }

        // ===== [4/6] Gemini LLM 분류 =====
        val classifications: Map<String, String>
        if (representatives.isNotEmpty() && canAttemptRemote) {
            onStepProgress?.invoke("AI가 분류하는 중...", 0, representatives.size)
            classifications = remote.classifyStoreNames(representatives)
        } else {
            classifications = emptyMap()
        }

        if (classifications.isEmpty() && ruleClassified.isEmpty() && similar.isEmpty()) {
            return resolvedCount
        }

        // ===== [5/6] 결과 전파 + Room 저장 + 벡터 DB 캐싱 =====
        val allClassifications = mutableMapOf<String, String>()
        allClassifications.putAll(ruleClassified)
        allClassifications.putAll(similar)
        val geminiClassifications = mutableMapOf<String, String>()

        for (group in groups) {
            val category = classifications[group.representative] ?: continue
            geminiClassifications[group.representative] = category
            for (member in group.members) {
                if (member != group.representative) {
                    geminiClassifications[member] = category
                }
            }
        }
        allClassifications.putAll(geminiClassifications)

        // Room 매핑 저장
        onStepProgress?.invoke("결과 저장 중...", classifications.size, representatives.size)
        if (ruleClassified.isNotEmpty()) {
            categoryRepository.saveMappings(
                ruleClassified.map { (store, category) -> store to category },
                "local"
            )
        }
        if (similar.isNotEmpty()) {
            categoryRepository.saveMappings(similar.toList(), "vector")
        }
        if (geminiClassifications.isNotEmpty()) {
            categoryRepository.saveMappings(
                geminiClassifications.map { (store, category) -> store to category },
                remote.mappingSource
            )
        }

        // 벡터 DB 캐싱
        try {
            if (shouldUseSemanticGrouping && groupingResult.embeddingsByStoreName.isNotEmpty()) {
                val embeddingTargets = geminiClassifications.filterKeys {
                    groupingResult.embeddingsByStoreName.containsKey(it)
                }
                storeEmbeddingRepository.saveStoreEmbeddings(
                    storeCategories = embeddingTargets,
                    source = remote.mappingSource,
                    embeddingsByStoreName = groupingResult.embeddingsByStoreName
                )
            }
        } catch (e: Exception) {
            MoneyTalkLogger.w("벡터 DB 캐싱 실패 (무시): ${e.message}")
        }

        // ===== [6/6] 지출 항목 카테고리 업데이트 =====
        val storeNamesToUpdate = expensesForClassification.map { it.storeName }.distinct()
            .filter { allClassifications.containsKey(it) }
        var updatedCount = 0
        var remoteUpdates = 0
        for ((idx, store) in storeNamesToUpdate.withIndex()) {
            allClassifications[store]?.let { newCategory ->
                val updated = expenseRepository.classifyUnclassifiedStore(store, newCategory)
                updatedCount += updated
                if (store in geminiClassifications) remoteUpdates += updated
            }
            if (idx % 10 == 0) {
                onStepProgress?.invoke("분류 결과 적용 중...", idx, storeNamesToUpdate.size)
            }
        }
        if (index != null && geminiClassifications.isNotEmpty()) {
            MoneyTalkLogger.lunaWrites(expenses = remoteUpdates, incomes = 0)
        }
        return updatedCount + resolvedCount
    }

    /**
     * 특정 지출의 카테고리를 수동 변경 (사용자 지정 + 자가 학습)
     *
     * 1. Room 매핑 업데이트
     * 2. 지출 항목 업데이트
     * 3. 벡터 DB에 source="user"로 저장
     * 4. 유사 가게명에 카테고리 전파 (유사도 >= 0.90)
     */
    override suspend fun updateExpenseCategory(expenseId: Long, storeName: String, newCategory: String) {
        // Room 매핑 업데이트/추가
        categoryRepository.saveMapping(storeName, newCategory, "user")
        categoryCache?.remember(storeName, newCategory, userChoice = true)

        // 지출 항목 업데이트
        expenseRepository.updateCategoryById(expenseId, newCategory)

        // 참조 리스트 캐시 무효화 (프롬프트에 반영)
        categoryReferenceProvider.invalidateCache()
        // 개인용은 이름 벡터를 유지하고 다음 비교 시 수정한 분류를 읽는다.
        if (personalIndex != null) return

        // 벡터 DB에 저장 (source="user"로 최고 신뢰도) - UPSERT 패턴으로 DB 접근 최소화
        try {
            storeEmbeddingRepository.upsertCategory(storeName, newCategory, "user")

            // 유사 가게에 전파
            val propagated =
                storeEmbeddingRepository.propagateCategoryToSimilarStores(storeName, newCategory)
            if (propagated > 0) {
            }
        } catch (e: Exception) {
            MoneyTalkLogger.w("벡터 DB 업데이트/전파 실패 (무시): ${e.message}")
        }

    }

    /**
     * 동일 가게명을 가진 모든 지출의 카테고리 일괄 변경 (자가 학습 포함)
     */
    override suspend fun updateCategoryForAllSameStore(storeName: String, newCategory: String) {
        // Room 매핑 업데이트/추가
        categoryRepository.saveMapping(storeName, newCategory, "user")
        categoryCache?.remember(storeName, newCategory, userChoice = true)

        // 해당 가게명의 모든 지출 업데이트
        expenseRepository.updateCategoryByStoreName(storeName, newCategory)

        // 참조 리스트 캐시 무효화 (프롬프트에 반영)
        categoryReferenceProvider.invalidateCache()
        // 개인용은 이름 벡터를 유지하고 다음 비교 시 수정한 분류를 읽는다.
        if (personalIndex != null) return

        // 벡터 DB에 저장 + 유사 가게 전파 - UPSERT 패턴으로 DB 접근 최소화
        try {
            storeEmbeddingRepository.upsertCategory(storeName, newCategory, "user")

            val propagated =
                storeEmbeddingRepository.propagateCategoryToSimilarStores(storeName, newCategory)
            if (propagated > 0) {
            }
        } catch (e: Exception) {
            MoneyTalkLogger.w("벡터 DB 업데이트/전파 실패 (무시): ${e.message}")
        }

    }

    /**
     * Firebase AI Logic 서비스 사용 가능 여부 확인
     */
    override suspend fun hasGeminiApiKey(): Boolean {
        return (personalIndex?.classifier ?: geminiRepository).hasApiKey()
    }

    override suspend fun canAttemptGeminiClassification(): Boolean {
        return (personalIndex?.classifier ?: geminiRepository).canAttemptClassification()
    }

    /**
     * 저신뢰도 임베딩 항목 Gemini 재분류
     */
    override suspend fun reclassifyLowConfidenceItems(confidenceThreshold: Float): Int {
        if (personalIndex != null) return 0
        try {
            val lowConfidenceItems =
                storeEmbeddingRepository.getLowConfidenceEmbeddings(confidenceThreshold)
            if (lowConfidenceItems.isEmpty()) {
                return 0
            }
            for (item in lowConfidenceItems) {
            }
            val storeNames = lowConfidenceItems.map { it.storeName }
            val classifications = geminiRepository.classifyStoreNames(storeNames)
            var reclassifiedCount = 0
            for ((storeName, newCategory) in classifications) {
                if (newCategory == "미분류") {
                    continue
                }
                categoryRepository.saveMapping(storeName, newCategory, geminiRepository.mappingSource)
                storeEmbeddingRepository.updateCategory(storeName, newCategory, geminiRepository.mappingSource)
                expenseRepository.updateCategoryByStoreName(storeName, newCategory)
                reclassifiedCount++
            }
            return reclassifiedCount
        } catch (e: Exception) {
            MoneyTalkLogger.e("재분류 실패: ${e.message}", e)
            return 0
        }
    }

    /**
     * 미분류 항목 수 조회
     */
    override suspend fun getUnclassifiedCount(): Int {
        return expenseRepository.getExpensesByCategoryOnce("미분류").size
    }

    /**
     * 벡터 DB 학습 현황 조회
     */
    override suspend fun getVectorCacheCount(): Int {
        return personalIndex?.count() ?: storeEmbeddingRepository.getEmbeddingCount()
    }

    /** 수입 유형과 기존 분류를 우선 적용하고, 판단이 필요한 묶음만 요청한다. */
    override suspend fun classifyUnclassifiedIncomes(
        onStepProgress: (suspend (step: String, current: Int, total: Int) -> Unit)?
    ): Int {
        onStepProgress?.invoke("미분류 수입 확인 중...", 0, 0)
        val pending = incomeRepository.getPendingClassifications()
        if (pending.isEmpty()) return 0
        val index = personalIndex
        val remote = index?.classifier ?: geminiRepository

        var classifiedCount = 0
        val remaining = mutableMapOf<String, IncomeClassificationGroup>()
        val descriptions = mutableMapOf<String, String>()
        var noContext = 0
        var tooLong = 0
        var filtered = 0
        for (group in IncomeClassificationGroup.from(pending)) {
            val source = group.sample.source
            val localCategory = INCOME_PRE_CLASSIFY[group.sample.type] ?: when {
                isTransferPattern(source) && !isPersonNameException(source) -> Category.TRANSFER_GENERAL.displayName
                else -> group.reusableCategory()
            }
            if (localCategory != null) {
                classifiedCount += incomeRepository.classifyPendingIncomes(group, localCategory)
                continue
            }

            val text = group.requestText()
            if (text == null) {
                noContext += group.ids.size
                continue
            }
            if (index != null && !LunaCategoryBatch.canSend(text)) {
                if (text.length > LunaCategoryBatch.MAX_TEXT_LENGTH) tooLong += group.ids.size
                else filtered += group.ids.size
                continue
            }
            val key = IncomeClassificationGroup.requestKey(remaining.size + 1)
            remaining[key] = group
            descriptions[key] = text
        }

        MoneyTalkLogger.heldIncomes(noContext, tooLong, filtered)
        if (remaining.isEmpty() || !remote.canAttemptClassification()) return classifiedCount
        onStepProgress?.invoke("AI가 수입을 분류하는 중...", classifiedCount, pending.size)
        val classifications = try {
            remote.classifyIncomeSources(descriptions)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            MoneyTalkLogger.e("수입 분류 실패: ${e.javaClass.simpleName}")
            return classifiedCount
        }
        var remoteUpdates = 0
        for ((key, category) in classifications) {
            val group = remaining[key] ?: continue
            remoteUpdates += incomeRepository.classifyPendingIncomes(group, category)
        }
        if (index != null && classifications.isNotEmpty()) {
            MoneyTalkLogger.lunaWrites(expenses = 0, incomes = remoteUpdates)
        }
        return classifiedCount + remoteUpdates
    }

    /**
     * 미분류 수입 수 조회
     */
    override suspend fun getUnclassifiedIncomeCount(): Int {
        return incomeRepository.getUnclassifiedIncomeCount()
    }

    /**
     * 미분류 항목이 없을 때까지 반복 분류
     * @param onProgress 진행 상황 콜백 (현재 라운드, 분류된 수, 남은 미분류 수)
     * @param onStepProgress 세부 단계 진행 콜백 (단계명, 현재, 전체)
     * @param maxRounds 최대 반복 횟수 (무한 루프 방지)
     * @return 총 분류된 항목 수
     */
    override suspend fun classifyAllUntilComplete(
        onProgress: suspend (round: Int, classifiedInRound: Int, remaining: Int) -> Unit,
        onStepProgress: (suspend (step: String, current: Int, total: Int) -> Unit)?,
        maxRounds: Int
    ): Int {
        var totalClassified = 0
        var round = 0

        while (round < maxRounds) {
            round++
            val remainingBefore = getUnclassifiedCount()

            if (remainingBefore == 0) {
                break
            }


            val classifiedInRound = classifyUnclassifiedExpenses(onStepProgress)
            totalClassified += classifiedInRound

            val remainingAfter = getUnclassifiedCount()
            onProgress(round, classifiedInRound, remainingAfter)

            // 더 이상 분류가 안 되면 종료 (진전이 없음)
            if (classifiedInRound == 0 || remainingAfter == remainingBefore) {
                break
            }

            // 고정 딜레이 제거: 429 발생 시 GeminiCategoryRepository 내부에서 백오프
        }

        return totalClassified
    }
}

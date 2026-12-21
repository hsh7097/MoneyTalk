package com.sanha.moneytalk.core.util

import com.sanha.moneytalk.core.model.Category
import com.sanha.moneytalk.core.model.CategoryType
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.Locale

data class LocalChatQueryRoute(
    val type: LocalChatQueryType,
    val queries: List<DataQuery>,
    val refundScope: RefundScope? = null
)

data class RefundScope(val issuer: String?, val calendarMonth: YearMonth?)

enum class LocalChatQueryType {
    TOTAL_EXPENSE,
    CATEGORY_EXPENSE,
    CATEGORY_BREAKDOWN,
    RECENT_EXPENSES,
    BUDGET_STATUS,
    UNCATEGORIZED,
    MONTHLY_TOTALS,
    DAILY_TOTALS,
    CARD_LIST,
    DUPLICATES,
    TOTAL_INCOME,
    SCOPED_EXPENSE,
    REFUNDS,
    LOCAL_ANALYTICS,
    CLARIFY_SCOPE
}

/**
 * Gemini 호출 없이 처리해도 안전한 정형 조회만 DataQuery로 변환한다.
 * 조언/분석/수정 의도가 섞인 문장은 기존 Gemini 3-step 경로로 넘긴다.
 */
object LocalChatQueryRouter {
    private val dateFormatter = DateTimeFormatter.ISO_LOCAL_DATE
    private const val FULL_RANGE_START_DATE = "1970-01-01"
    private const val DEFAULT_RECENT_LIMIT = 10
    private const val MAX_RECENT_LIMIT = 50

    fun tryRoute(
        message: String,
        today: LocalDate = LocalDate.now()
    ): LocalChatQueryRoute? {
        val raw = normalize(message)
        val normalized = englishShortcuts[raw] ?: raw
        if (normalized.isBlank()) return null
        if (hasAny(normalized, listOf("바꿔", "변경", "설정", "삭제", "수정", "추가", "정리", "지워"))) return null
        if (normalized in setOf("요일별지출패턴보여줘", "이번달요일별지출보여줘", "요일별지출보여줘")) {
            return LocalChatQueryRoute(LocalChatQueryType.LOCAL_ANALYTICS, listOf(
                DataQuery(type = QueryType.ANALYTICS, groupBy = "dayOfWeek", metrics = listOf(AnalyticsMetric("sum")))
            ))
        }
        topStores.matchEntire(normalized)?.let { match ->
            val count = match.groupValues[1].toIntOrNull()?.coerceIn(1, MAX_RECENT_LIMIT) ?: return null
            return LocalChatQueryRoute(LocalChatQueryType.LOCAL_ANALYTICS, listOf(
                DataQuery(type = QueryType.ANALYTICS, groupBy = "storeName", metrics = listOf(AnalyticsMetric("sum")), topN = count)
            ))
        }
        if (hasAny(normalized, nonLookupIntentKeywords)) return null
        val scopes = issuerAliases.filter { (_, aliases) -> hasAny(normalized, aliases) }
        val months = monthPattern.findAll(normalized).toList()
        if (hasAny(normalized, listOf("환불", "승인취소", "결제취소", "출금취소"))) {
            if (scopes.size > 1 || months.size > 1) return clarify()
            val issuer = scopes.keys.singleOrNull()
            val month = months.singleOrNull()
            if (!hasOnlyLookupWords(normalized, issuer, null, refundWords)) return clarify()
            val requested = if (month == null) null else parseMonth(month, today, normalized) ?: return clarify()
            return LocalChatQueryRoute(LocalChatQueryType.REFUNDS, emptyList(), RefundScope(issuer, requested))
        }
        if (scopes.isNotEmpty() || months.isNotEmpty()) {
            if (scopes.size > 1 || months.size > 1) return clarify()
            val issuer = scopes.keys.singleOrNull()
            return scopedQuery(normalized, today, issuer, months.singleOrNull())
        }
        if (hasAny(normalized, listOf("환불", "승인취소", "은행", "체크카드", "신용카드", "원미만", "원이상")) ||
            (normalized.contains("카드") && hasAny(normalized, expenseKeywords) &&
                !hasAny(normalized, listOf("사용카드목록", "사용카드리스트", "사용카드보여"))) ||
            Regex("""\d+(년|일|주|원|분기)""").containsMatchIn(normalized)
        ) return clarify()
        if (hasUnsupportedPeriod(normalized) && !isAllowedYearlyMonthlyTotals(normalized)) {
            return null
        }

        if (isBudgetStatusLookup(normalized)) {
            return LocalChatQueryRoute(
                type = LocalChatQueryType.BUDGET_STATUS,
                queries = listOf(DataQuery(type = QueryType.BUDGET_STATUS))
            )
        }

        if (isUncategorizedLookup(normalized)) {
            return LocalChatQueryRoute(
                type = LocalChatQueryType.UNCATEGORIZED,
                queries = listOf(
                    DataQuery(
                        type = QueryType.UNCATEGORIZED_LIST,
                        limit = extractLimit(normalized) ?: 20
                    )
                )
            )
        }

        if (isDuplicateLookup(normalized)) {
            return LocalChatQueryRoute(
                type = LocalChatQueryType.DUPLICATES,
                queries = listOf(DataQuery(type = QueryType.DUPLICATE_LIST))
            )
        }

        if (isCardListLookup(normalized)) {
            return LocalChatQueryRoute(
                type = LocalChatQueryType.CARD_LIST,
                queries = listOf(DataQuery(type = QueryType.CARD_LIST))
            )
        }

        if (isRecentExpenseLookup(normalized)) {
            if (!hasOnlyLookupWords(normalized, null, null, expenseWords)) return clarify()
            return LocalChatQueryRoute(
                type = LocalChatQueryType.RECENT_EXPENSES,
                queries = listOf(
                    DataQuery(
                        type = QueryType.EXPENSE_LIST,
                        startDate = FULL_RANGE_START_DATE,
                        endDate = today.format(dateFormatter),
                        limit = extractLimit(normalized) ?: DEFAULT_RECENT_LIMIT
                    )
                )
            )
        }

        if (isMonthlyTotalsLookup(normalized)) {
            val yearlyRange = buildYearlyRangeIfRequested(normalized, today)
            return LocalChatQueryRoute(
                type = LocalChatQueryType.MONTHLY_TOTALS,
                queries = listOf(
                    DataQuery(
                        type = QueryType.MONTHLY_TOTALS,
                        startDate = yearlyRange?.first,
                        endDate = yearlyRange?.second
                    )
                )
            )
        }

        if (isDailyTotalsLookup(normalized)) {
            return LocalChatQueryRoute(
                type = LocalChatQueryType.DAILY_TOTALS,
                queries = listOf(DataQuery(type = QueryType.DAILY_TOTALS))
            )
        }

        if (isCategoryBreakdownLookup(normalized)) {
            return LocalChatQueryRoute(
                type = LocalChatQueryType.CATEGORY_BREAKDOWN,
                queries = listOf(DataQuery(type = QueryType.EXPENSE_BY_CATEGORY))
            )
        }

        val category = findExpenseCategory(normalized)
        if (category != null && isLookupQuestion(normalized)) {
            if (!hasOnlyLookupWords(normalized, null, category, expenseWords)) return clarify()
            val queryType = if (isListLookup(normalized)) {
                QueryType.EXPENSE_LIST
            } else {
                QueryType.TOTAL_EXPENSE
            }
            return LocalChatQueryRoute(
                type = LocalChatQueryType.CATEGORY_EXPENSE,
                queries = listOf(
                    DataQuery(
                        type = queryType,
                        category = category.displayName,
                        limit = if (queryType == QueryType.EXPENSE_LIST) {
                            extractLimit(normalized) ?: DEFAULT_RECENT_LIMIT
                        } else {
                            null
                        }
                    )
                )
            )
        }

        if (isTotalIncomeLookup(normalized)) {
            return LocalChatQueryRoute(
                type = LocalChatQueryType.TOTAL_INCOME,
                queries = listOf(DataQuery(type = QueryType.TOTAL_INCOME))
            )
        }

        if (isTotalExpenseLookup(normalized)) {
            if (!hasOnlyLookupWords(normalized, null, null, expenseWords)) return clarify()
            return LocalChatQueryRoute(
                type = LocalChatQueryType.TOTAL_EXPENSE,
                queries = listOf(DataQuery(type = QueryType.TOTAL_EXPENSE))
            )
        }

        return null
    }

    // 영문 기본 질문도 같은 기기 내 조회 경로를 쓴다.
    private val englishShortcuts = mapOf(
        "howmuchdidispendthismonth?" to "이번달총지출얼마야?",
        "howmuchwasrefundedthismonth?" to "이번달환불얼마야?",
        "showthismonth'sspendingbycategory" to "이번달카테고리별지출보여줘",
        "showmytop5storesthismonth" to "이번달가장많이쓴가게top5보여줘",
        "showmyspendingpatternbyweekday" to "요일별지출패턴보여줘"
    )

    private val topStores = Regex("""(?:이번달)?가장많이쓴가게top(\d+)(?:개)?(?:보여줘|알려줘)?[?.!]*""")
    private val monthPattern = Regex("""(?:(\d{4})년)?(\d{1,2})월(?!별|마다)""")
    private val issuerAliases = mapOf(
        "카카오뱅크" to listOf("카카오뱅크", "카뱅", "kakaobank"),
        "국민은행" to listOf("kb국민은행", "국민은행", "kb은행", "kbbank"),
        "국민카드" to listOf("kb국민카드", "kb국민체크", "국민카드", "국민체크", "kb카드", "kbcard"),
        "신한카드" to listOf("신한카드"),
        "삼성카드" to listOf("삼성카드"),
        "현대카드" to listOf("현대카드"),
        "우리카드" to listOf("우리카드")
    )

    private fun clarify() = LocalChatQueryRoute(LocalChatQueryType.CLARIFY_SCOPE, emptyList())

    /** 조건을 잃은 전체 합계를 만들지 않는다. 월 지정은 달력 월, 이번 달은 사용자의 월 시작일을 따른다. */
    private fun scopedQuery(
        question: String,
        today: LocalDate,
        issuer: String?,
        month: MatchResult?
    ): LocalChatQueryRoute? {
        if (!isLookupQuestion(question)) return null
        if (hasUnsupportedPeriod(question) || hasAny(question, listOf(
                "대비", "환불", "취소", "수입", "입금", "예산", "요일", "월별", "일별", "카테고리별",
                "미분류", "중복", "이상", "이하", "빼고", "제외", "부터", "까지", "카드목록"
            )) || Regex("""\d+(일|원|주)""").containsMatchIn(question)
        ) return clarify()
        val requested = if (month == null) null else parseMonth(month, today, question) ?: return clarify()
        val category = findExpenseCategory(question)
        if (!hasOnlyLookupWords(question, issuer, category, expenseWords)) return clarify()
        val list = hasAny(question, listOf("내역", "리스트", "목록", "최근"))
        if (!list && category == null && !hasAny(question, expenseKeywords + "돈")) return clarify()
        val query = DataQuery(
            type = if (list) QueryType.EXPENSE_LIST else QueryType.TOTAL_EXPENSE,
            startDate = requested?.atDay(1)?.format(dateFormatter),
            endDate = requested?.atEndOfMonth()?.format(dateFormatter),
            category = category?.displayName,
            cardName = issuer,
            limit = if (list) extractLimit(question) ?: DEFAULT_RECENT_LIMIT else null
        )
        return LocalChatQueryRoute(LocalChatQueryType.SCOPED_EXPENSE, listOf(query))
    }

    private fun parseMonth(match: MatchResult, today: LocalDate, question: String): YearMonth? {
        val m = match.groupValues[2].toIntOrNull() ?: return null
        val y = match.groupValues[1].toIntOrNull() ?: if (m > today.monthValue) today.year - 1 else today.year
        if (m !in 1..12 || y !in 1970..9999 || "이번달" in question) return null
        return YearMonth.of(y, m)
    }

    private val lookupWords = Regex(
        """이번달|이달|금월|전체|합계|총액|총|금액|얼마나|얼마|조회|확인|현황|보여|알려|해줘|주세요|줘|나요|인가요|이야|야|있어|있니|몇건|몇개|했어|내역|목록|리스트|으로|에서|로|은|는|이|가|만|을|를|의|요|[?.!]"""
    )
    private val expenseWords = Regex("""순지출|지출|결제|소비|사용|썼어|썼지|썼나|쓴|돈|최근|마지막|(?:\d+|한|두|세|네|다섯|여섯|일곱|여덟|아홉|열)(?:개|건)""")
    private val refundWords = Regex("""환불|승인취소|결제취소|출금취소|받았어|받은|됐어|됐지|연결대기|미연결|연결한|연결된""")

    // 상호, 계좌, 두 번째 분류 등을 무시한 전체 합계로 답하지 않는다.
    private fun hasOnlyLookupWords(
        text: String,
        issuer: String?,
        category: Category?,
        words: Regex
    ): Boolean {
        var rest = monthPattern.replace(text, "")
        if (issuer != null) {
            val alias = issuerAliases.getValue(issuer).firstOrNull { it in rest } ?: return false
            rest = rest.replace(alias, "")
        }
        if (category != null) {
            val alias = categoryAliases.firstOrNull { it.category == category && it.normalizedAlias in rest } ?: return false
            rest = rest.replaceFirst(alias.normalizedAlias, "")
        }
        return lookupWords.replace(words.replace(rest, ""), "").isEmpty()
    }

    private fun normalize(message: String): String =
        message.trim()
            .lowercase(Locale.KOREA)
            .replace("\\s+".toRegex(), "")

    private fun isLookupQuestion(message: String): Boolean =
        hasAny(message, lookupKeywords)

    private fun isBudgetStatusLookup(message: String): Boolean =
        message.contains("예산") &&
            isLookupQuestion(message) &&
            !hasAny(message, budgetMutationKeywords)

    private fun isUncategorizedLookup(message: String): Boolean =
        message.contains("미분류") &&
            isLookupQuestion(message) &&
            !hasAny(message, uncategorizedMutationKeywords)

    private fun isDuplicateLookup(message: String): Boolean =
        message.contains("중복") &&
            hasAny(message, listOf("지출", "결제", "내역", "항목", "있어", "조회", "보여"))

    private fun isCardListLookup(message: String): Boolean =
        hasAny(message, listOf("카드목록", "카드리스트", "사용카드", "카드보여")) ||
            (message.contains("카드") && hasAny(message, listOf("목록", "리스트", "보여", "조회")))

    private fun isRecentExpenseLookup(message: String): Boolean =
        hasAny(message, listOf("최근", "마지막")) &&
            hasAny(message, listOf("지출", "결제", "소비", "내역", "항목")) &&
            isLookupQuestion(message)

    private fun isMonthlyTotalsLookup(message: String): Boolean =
        hasAny(message, listOf("월별", "월마다")) &&
            hasAny(message, expenseKeywords) &&
            isLookupQuestion(message)

    private fun isAllowedYearlyMonthlyTotals(message: String): Boolean =
        message.contains("올해") && isMonthlyTotalsLookup(message)

    private fun isDailyTotalsLookup(message: String): Boolean =
        hasAny(message, listOf("일별", "날짜별", "하루별")) &&
            hasAny(message, expenseKeywords) &&
            isLookupQuestion(message)

    private fun isCategoryBreakdownLookup(message: String): Boolean =
        hasAny(message, listOf("카테고리별", "분류별")) &&
            hasAny(message, expenseKeywords + listOf("내역", "합계")) &&
            isLookupQuestion(message)

    private fun isListLookup(message: String): Boolean =
        hasAny(message, listOf("내역", "목록", "리스트", "보여", "최근"))

    private fun isTotalIncomeLookup(message: String): Boolean =
        hasAny(message, listOf("수입", "입금")) &&
            isLookupQuestion(message) &&
            !hasAny(message, mutationKeywords)

    private fun isTotalExpenseLookup(message: String): Boolean =
        (hasAny(message, expenseKeywords) || message.contains("돈")) &&
            isLookupQuestion(message)

    private fun hasUnsupportedPeriod(message: String): Boolean =
        hasAny(
            message,
            listOf(
                "지난",
                "작년",
                "어제",
                "오늘",
                "이번주",
                "지난주",
                "전월",
                "전년",
                "개월",
                "한달",
                "월부터",
                "월까지"
            )
        )

    private fun buildYearlyRangeIfRequested(
        message: String,
        today: LocalDate
    ): Pair<String, String>? {
        if (!message.contains("올해")) return null
        return "${today.year}-01-01" to today.format(dateFormatter)
    }

    private fun findExpenseCategory(message: String): Category? =
        categoryAliases.firstOrNull { alias ->
            message.contains(alias.normalizedAlias)
        }?.category

    private fun extractLimit(message: String): Int? {
        val number = """(\d+)(?:개|건)""".toRegex()
            .find(message)
            ?.groupValues?.get(1)
            ?.toIntOrNull()
            ?: koreanNumberMap.entries.firstOrNull { (word, _) ->
                message.contains("${word}개") || message.contains("${word}건")
            }?.value
        return number?.coerceIn(1, MAX_RECENT_LIMIT)
    }

    private fun hasAny(message: String, keywords: List<String>): Boolean =
        keywords.any { message.contains(it) }

    private data class CategoryAlias(
        val normalizedAlias: String,
        val category: Category
    )

    private val categoryAliases: List<CategoryAlias> by lazy {
        Category.expenseEntries
            .filter { it.categoryType == CategoryType.EXPENSE }
            .flatMap { category ->
                buildCategoryAliases(category).map { alias ->
                    CategoryAlias(normalize(alias), category)
                }
            }
            .filterNot { it.normalizedAlias in ambiguousCategoryAliases }
            .distinctBy { it.normalizedAlias }
            .sortedByDescending { it.normalizedAlias.length }
    }

    private fun buildCategoryAliases(category: Category): Set<String> {
        val displayName = category.displayName
        val withoutSlash = displayName.replace("/", "")
        val aliases = mutableSetOf(displayName, withoutSlash)
        displayName.split("/").forEach { part ->
            if (part.length >= 2) {
                aliases.add(part)
                aliases.add("${part}비")
            }
        }
        if (!displayName.endsWith("비")) {
            aliases.add("${displayName}비")
            aliases.add("${withoutSlash}비")
        }
        return aliases
    }

    private val lookupKeywords = listOf(
        "얼마",
        "몇",
        "보여",
        "조회",
        "알려",
        "내역",
        "목록",
        "리스트",
        "현황",
        "합계",
        "총",
        "쓴",
        "썼",
        "사용",
        "남았",
        "남은",
        "있어"
    )

    private val expenseKeywords = listOf(
        "지출",
        "소비",
        "결제",
        "쓴",
        "썼",
        "사용"
    )

    private val nonLookupIntentKeywords = listOf(
        "분석",
        "비교",
        "추세",
        "패턴",
        "줄일",
        "줄여",
        "절약",
        "추천",
        "조언",
        "상담",
        "어때",
        "많아",
        "많은",
        "많이",
        "많은편",
        "많은지",
        "적절",
        "평가",
        "봐줘",
        "과소비",
        "낭비",
        "부담",
        "늘었",
        "늘어",
        "증가",
        "감소",
        "왜",
        "원인",
        "리포트",
        "심층"
    )

    private val mutationKeywords = listOf(
        "설정",
        "변경",
        "바꿔",
        "수정",
        "삭제",
        "추가",
        "분류"
    )

    private val budgetMutationKeywords = mutationKeywords + listOf("만원", "원으로")
    private val uncategorizedMutationKeywords = listOf(
        "변경",
        "바꿔",
        "수정",
        "삭제",
        "추가",
        "정리"
    )

    private val ambiguousCategoryAliases = setOf("쇼핑")

    private val koreanNumberMap = mapOf(
        "한" to 1,
        "두" to 2,
        "세" to 3,
        "네" to 4,
        "다섯" to 5,
        "여섯" to 6,
        "일곱" to 7,
        "여덟" to 8,
        "아홉" to 9,
        "열" to 10
    )
}

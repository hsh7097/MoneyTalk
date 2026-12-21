package com.sanha.moneytalk.core.recurring

import com.sanha.moneytalk.core.database.entity.ExpenseEntity
import com.sanha.moneytalk.core.database.entity.isIncludedInExpenseStats
import com.sanha.moneytalk.core.model.Category
import com.sanha.moneytalk.core.model.TransferDirection
import com.sanha.moneytalk.core.recurring.FixedChargePattern.Kind
import java.security.MessageDigest
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId

/** UI에는 원문과 회선 번호를 넘기지 않는다. 저장 직전에 동일한 근거인지 재검사한다. */
data class RecurringEvidence(
    val id: Long,
    val date: LocalDate,
    val amount: Int,
    val isFixed: Boolean
)

data class RecurringSuggestion(
    val rule: FixedPhraseRule,
    val kind: Kind,
    val records: List<RecurringEvidence>,
    val reviewName: String?,
    val category: String?
) {
    val pendingIds = records.filterNot { it.isFixed }.map { it.id }.toSet()
    val latest get() = records.first()
}

/** 일치 키는 문구, 회선, 카드, 거래 유형, 월 표시 규칙과 필요한 경우 보험료까지 포함한다. */
data class FixedPhraseRule(
    val key: String,
    val label: String,
    val card: String,
    val day: Int,
    val amount: Int?
) {
    val id get() = "$key-$day"

    fun matches(row: ExpenseEntity, date: LocalDate): Boolean {
        if (!FixedChargePattern.isBillingDate(date, day) || (amount != null && row.amount != amount)) return false
        return FixedChargePattern.choices(row.storeName, date).any { pattern ->
            RecurringSuggestions.eligible(row, pattern.kind) && keyFor(row, pattern, amount) == key
        }
    }

    companion object {
        internal fun keyFor(row: ExpenseEntity, pattern: FixedChargePattern, amount: Int?): String =
            digest(listOf(pattern.key, pattern.monthOffset, FixedChargePattern.normalized(row.cardName),
                row.transactionType, amount).joinToString("\u0000"))

        internal fun digest(value: String): String = MessageDigest.getInstance("SHA-256")
            .digest(value.toByteArray()).joinToString("") { (it.toInt() and 255).toString(16).padStart(2, '0') }
    }
}

/** 3개 연속 달이 기준이다. 고정 표시가 없어도 날짜와 사용처가 같으면 검토할 수 있다. */
object RecurringSuggestions {
    private const val MONTHS = 3
    private val ordinaryCategories = setOf(
        Category.FOOD, Category.DELIVERY, Category.CAFE_SNACK, Category.DRINKING, Category.ONLINE_SHOPPING,
        Category.FASHION_SHOPPING, Category.TRANSPORT, Category.CAR, Category.TRAVEL, Category.BEAUTY
    ).map { it.displayName }.toSet()
    private val regularCategories = setOf(Category.INSURANCE, Category.SUBSCRIPTION, Category.HOUSING_TELECOM)
        .map { it.displayName }.toSet()
    private val privateName = Regex("""[^\p{L} .&()_-]""")
    private data class Entry(val row: ExpenseEntity, val date: LocalDate, val pattern: FixedChargePattern)
    private data class Key(val card: String, val store: String, val offset: Int?, val type: String)

    internal fun eligible(row: ExpenseEntity, kind: Kind): Boolean {
        if (!row.isIncludedInExpenseStats() || row.amount <= 0 || row.cardName.isBlank()) return false
        if (row.transactionType == "TRANSFER") {
            return row.transferDirection == TransferDirection.WITHDRAWAL.dbValue &&
                kind != Kind.OTHER && row.category != Category.TRANSFER_SELF.displayName
        }
        return row.transactionType == "EXPENSE" && (kind != Kind.OTHER || row.category !in ordinaryCategories)
    }

    fun find(rows: List<ExpenseEntity>, now: Instant, zone: ZoneId): List<RecurringSuggestion> {
        val today = now.atZone(zone).toLocalDate()
        val current = YearMonth.from(today)
        val first = current.minusMonths(MONTHS.toLong()).atDay(1)
        val entries = rows.asSequence().filter { it.id > 0 && it.dateTime <= now.toEpochMilli() }
            .distinctBy { it.id }.flatMap { row ->
                val date = Instant.ofEpochMilli(row.dateTime).atZone(zone).toLocalDate()
                if (date < first) emptyList() else FixedChargePattern.choices(row.storeName, date)
                    .map { Entry(row, date, it) }
            }.groupBy {
                Key(FixedChargePattern.normalized(it.row.cardName), it.pattern.key, it.pattern.monthOffset, it.row.transactionType)
            }
        val candidates = entries.values.flatMap { group ->
            if (group.size < MONTHS) return@flatMap emptyList()
            val insurance = group.first().pattern.kind == Kind.INSURANCE
            val series = if (insurance) group.groupBy { it.row.amount }.values else listOf(group)
            series.mapNotNull { suggest(it, current, insurance) }
        }
        return candidates.distinctBy { it.records.map { e -> e.id } }.distinctBy { it.rule.id }
            .sortedWith(compareBy<RecurringSuggestion> { it.kind == Kind.OTHER }.thenByDescending { it.latest.date })
    }

    private fun suggest(entries: List<Entry>, current: YearMonth, insurance: Boolean): RecurringSuggestion? {
        val byMonth = entries.groupBy { YearMonth.from(it.date) }
        val last = byMonth.keys.maxOrNull() ?: return null
        if (last < current.minusMonths(1)) return null
        val evidence = (0 until MONTHS).map { i ->
            byMonth[last.minusMonths(i.toLong())]?.singleOrNull() ?: return null
        }
        val mostRecent = evidence.first()
        val pattern = mostRecent.pattern
        val rows = evidence.map { it.row }
        if (mostRecent.row.isFixed || rows.any { !eligible(it, pattern.kind) }) return null
        val day = FixedChargePattern.billingDay(evidence.map { it.date }) ?: return null
        val category = rows.map { it.category }.distinct().singleOrNull()
        val constant = rows.map { it.amount }.distinct().singleOrNull()
        val generic = pattern.kind == Kind.OTHER && category !in regularCategories
        if (generic && constant == null && category != Category.UNCLASSIFIED.displayName &&
            category != Category.ETC.displayName
        ) return null
        val amount = constant.takeIf { insurance || generic }
        val rule = FixedPhraseRule(
            FixedPhraseRule.keyFor(mostRecent.row, pattern, amount), pattern.label,
            FixedChargePattern.masked(mostRecent.row.cardName), day, amount
        )
        // 월별 원문, 회선·보험 식별자, 결제 수치와 신상 정보로 보이는 짧은 이름은 요청에 넣지 않는다.
        val reviewName = mostRecent.row.storeName.trim().takeIf {
            generic && it.length in 4..48 && !privateName.containsMatchIn(it) &&
                (category == null || category == Category.UNCLASSIFIED.displayName || category == Category.ETC.displayName)
        }
        return RecurringSuggestion(
            rule, pattern.kind,
            evidence.map { RecurringEvidence(it.row.id, it.date, it.row.amount, it.row.isFixed) },
            reviewName, category
        )
    }
}

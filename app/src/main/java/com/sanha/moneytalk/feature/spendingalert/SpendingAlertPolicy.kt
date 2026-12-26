package com.sanha.moneytalk.feature.spendingalert

import com.sanha.moneytalk.core.database.entity.ExpenseEntity
import com.sanha.moneytalk.core.database.entity.isIncludedInExpenseStats
import com.sanha.moneytalk.core.model.Category
import com.sanha.moneytalk.core.util.StoreNameNormalizer
import java.text.Normalizer
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.temporal.ChronoUnit

enum class SpendingBasis { CATEGORY, MERCHANT }

enum class SpendingMetrics { COUNT, AMOUNT, BOTH }

data class SpendingAlertOptions(
    val enabled: Boolean = false,
    val basis: SpendingBasis = SpendingBasis.CATEGORY,
    val categories: Set<String> = emptySet(),
    val merchants: Set<String> = emptySet(),
    val excludeFixed: Boolean = false,
    val minimumAmount: Int = 0,
    val animated: Boolean = true,
    val metrics: SpendingMetrics = SpendingMetrics.BOTH
) {
    val selection: Set<String>
        get() = if (basis == SpendingBasis.CATEGORY) categories else merchants
}

internal enum class WalletScene { DELIVERY, SHOPPING, CAFE, WALLET }

/** 검색용 부분 일치를 쓰지 않는다. 쿠팡, 쿠팡이츠, 와우 멤버십은 각각 다른 결제다. */
internal object AlertMerchant {
    private val company = Regex("""^(?:\(주\)|주식회사)|(?:\(주\)|주식회사)$""")
    private val spaces = Regex("""\s+""")

    fun display(raw: String): String {
        val name = Normalizer.normalize(raw, Normalizer.Form.NFKC)
            .trim().replace(company, "").trim().replace(spaces, " ")
        return when (StoreNameNormalizer.normalizeForComparison(name)) {
            "배달의민족", "배민", "baemin", "우아한형제들" -> "배달의민족"
            "쿠팡이츠", "coupangeats" -> "쿠팡이츠"
            "쿠팡", "coupang", "쿠팡(쿠페이)", "쿠팡(쿠페이)(일시불)", "쿠팡(쿠페이)-쿠" -> "쿠팡"
            "요기요", "yogiyo" -> "요기요"
            else -> name
        }
    }

    fun key(raw: String) = StoreNameNormalizer.normalizeForComparison(display(raw))

    fun scene(store: String, category: String): WalletScene {
        val merchant = key(store)
        return when {
            merchant in setOf("배달의민족", "쿠팡이츠", "요기요", "땡겨요", "먹깨비", "배달특급", "위메프오") ->
                WalletScene.DELIVERY
            merchant == "쿠팡" -> WalletScene.SHOPPING
            else -> when (Category.fromDisplayName(category)) {
                Category.DELIVERY -> WalletScene.DELIVERY
                Category.ONLINE_SHOPPING, Category.FASHION_SHOPPING -> WalletScene.SHOPPING
                Category.CAFE_SNACK -> WalletScene.CAFE
                else -> WalletScene.WALLET
            }
        }
    }
}

internal data class AlertPeriod(
    val start: Long,
    val through: Long,
    val previousStart: Long,
    val previousThrough: Long
) {
    companion object {
        /** 월말 시작일은 월 길이에 맞추고, 지난달도 같은 경과 일수와 시각까지만 센다. */
        fun at(time: Long, startDay: Int, zone: ZoneId = ZoneId.systemDefault()): AlertPeriod {
            val now = Instant.ofEpochMilli(time).atZone(zone)
            fun first(month: YearMonth) = month.atDay(startDay.coerceIn(1, month.lengthOfMonth()))
            fun midnight(day: LocalDate) = day.atStartOfDay(zone).toInstant().toEpochMilli()
            val current = YearMonth.from(now)
            val month = if (now.toLocalDate() < first(current)) current.minusMonths(1) else current
            val start = first(month)
            val previous = first(month.minusMonths(1))
            val days = ChronoUnit.DAYS.between(start, now.toLocalDate())
            val until = previous.plusDays(days).atTime(now.toLocalTime()).atZone(zone).toInstant()
            return AlertPeriod(
                midnight(start), time, midnight(previous), minOf(midnight(start) - 1, until.toEpochMilli())
            )
        }
    }
}

internal data class SpendingTally(val count: Int, val amount: Long)

internal data class SpendingNotice(val entries: List<SpendingAlert>, val fromLock: Boolean = false) {
    val scene = entries.map { it.scene }.distinct().singleOrNull() ?: WalletScene.WALLET
    val total = entries.sumOf { it.amount.toLong() }
}

internal data class SpendingAlert(
    val expenseId: Long,
    val store: String,
    val category: String,
    val amount: Int,
    val basis: SpendingBasis,
    val group: String,
    val period: AlertPeriod,
    val current: SpendingTally,
    val previous: SpendingTally,
    val paidAt: Long = period.through,
    val refundApplied: Boolean = false,
    val monthlyIds: List<Long> = emptyList(),
    val excludeFixed: Boolean = false
) {
    val scene get() = AlertMerchant.scene(store, category)
}

/** 저장된 분류와 가게명을 읽기만 한다. 화면을 띄우는 조건과 횟수 집계에 같은 그룹을 사용한다. */
internal object SpendingAlertPolicy {
    fun fresh(receivedAt: Long, purchaseAt: Long, now: Long): Boolean =
        receivedAt in (now - 120_000L)..(now + 15_000L) &&
            purchaseAt in (now - 180_000L)..(now + 60_000L)

    private fun categoryOf(raw: String): String {
        if (raw.isBlank()) return Category.UNCLASSIFIED.displayName
        val known = Category.fromDisplayName(raw)
        return if (known == Category.ETC) raw else known.displayName
    }

    private fun eligible(row: ExpenseEntity, options: SpendingAlertOptions) =
        row.transactionType == "EXPENSE" && row.isIncludedInExpenseStats() &&
            row.spendingAmount > 0 && !(options.excludeFixed && row.isFixed)

    fun group(row: ExpenseEntity, options: SpendingAlertOptions, onUnknownCategoryMismatch: () -> Unit = {}): String? {
        if (!options.enabled || !eligible(row, options) || row.spendingAmount < options.minimumAmount) return null
        return when (options.basis) {
            SpendingBasis.MERCHANT -> {
                val name = AlertMerchant.display(row.storeName)
                name.takeIf {
                    it.isNotBlank() && (options.merchants.isEmpty() ||
                        options.merchants.any { selected -> AlertMerchant.key(selected) == AlertMerchant.key(name) })
                }
            }
            SpendingBasis.CATEGORY -> {
                val name = categoryOf(row.category)
                val parent = Category.fromDisplayName(name).parentCategory?.displayName
                when {
                    options.categories.isEmpty() || name in options.categories -> name
                    parent in options.categories -> parent
                    else -> {
                        if (name == Category.UNCLASSIFIED.displayName) onUnknownCategoryMismatch()
                        null
                    }
                }
            }
        }
    }

    fun summarize(
        purchase: ExpenseEntity,
        rows: List<ExpenseEntity>,
        returned: Map<String, Int>,
        options: SpendingAlertOptions,
        period: AlertPeriod
    ): SpendingAlert? {
        val label = group(purchase, options) ?: return null
        val byStore = options.basis == SpendingBasis.MERCHANT
        val storeKey = if (byStore) AlertMerchant.key(label) else ""
        val categories = Category.fromDisplayName(label).displayNamesIncludingSub
            .takeIf { label in it } ?: listOf(label)
        val seen = HashSet<String>()
        var remaining = 0
        // 횟수와 내역 보기가 같은 기준을 사용하도록 실제 합산한 거래만 모은다.
        val monthlyIds = mutableListOf<Long>()
        var net = 0L
        var previousCount = 0
        var previousNet = 0L
        for (row in rows) {
            if (!eligible(row, options)) continue
            if (row.dateTime == purchase.dateTime && row.id > purchase.id) continue
            if (byStore) {
                if (AlertMerchant.key(row.storeName) != storeKey) continue
            } else if (categoryOf(row.category) !in categories) continue
            if (row.smsId.isNotBlank() && !seen.add(row.smsId)) continue
            val amount = row.spendingAmount - (returned[row.smsId] ?: 0)
            if (amount <= 0) continue
            when (row.dateTime) {
                in period.start..period.through -> {
                    monthlyIds.add(row.id)
                    net += amount
                    if (row.id == purchase.id) remaining = amount
                }
                in period.previousStart..period.previousThrough -> {
                    previousCount++
                    previousNet += amount
                }
            }
        }
        if (remaining <= 0) return null
        return SpendingAlert(
            purchase.id, purchase.storeName, categoryOf(purchase.category), remaining, options.basis,
            label, period, SpendingTally(monthlyIds.size, net), SpendingTally(previousCount, previousNet),
            purchase.dateTime, remaining < purchase.spendingAmount, monthlyIds, options.excludeFixed
        )
    }
}

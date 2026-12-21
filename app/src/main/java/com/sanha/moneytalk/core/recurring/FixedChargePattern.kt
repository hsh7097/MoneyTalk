package com.sanha.moneytalk.core.recurring

import java.text.Normalizer
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth
import java.util.Locale

/** 결제처 비교에만 사용한다. 회선 번호가 들어갈 수 있는 key는 기기 밖으로 내보내지 않는다. */
class FixedChargePattern private constructor(
    val key: String,
    val label: String,
    val kind: Kind,
    val monthOffset: Int? = null
) {
    enum class Kind { TELECOM, MANAGEMENT, INSURANCE, BILL, SUBSCRIPTION, OTHER }

    companion object {
        private val spaces = Regex("""\s+""")
        private val separators = Regex("""[\s._()/+\-]""")
        private val insurer = Regex("""^(삼성화재|삼성화|현대해상|현대해|메리츠화재|메리츠|db손해보험|db손해|한화손해보험|한화손해|흥국화재|흥국화)(?:보험료?)?[0-9]*$""")
        private val phone = Regex("""^(kt|케이티|skt?|sk텔레콤|sk브로드밴드|에스케이텔레콤|lg유플러스)(통신요금|통신비|요금|인터넷|휴대폰|모바일)?([0-9]*)(월)?$""")
        private val datedBill = Regex("""([0-9]{1,6})월(분)?$""")
        private val household = Regex("""관리비|관리사무소|공동주택""")
        private val bill = Regex("""도시가스|전기요금|전기료|한국전력|수도요금|상하수도|렌탈료?|임대료|월세|학원비|통신요금|통신비|알뜰폰""")
        private val subscription = Regex("""구독|멤버십|멤버쉽|정기결제|정기배송|넷플릭스|netflix|유튜브프리미엄|쿠팡와우|로켓와우|쿠팡플레이""")
        private val ordinary = Regex("""쿠팡|coupang|배달|이츠|마켓|마트|쇼핑|편의점|주유|sk에너지|sk스토아|kt알파|kt&g|카페|택시|식당|충전소|sk하이닉스""")
        private val sensitiveDigits = Regex("""[0-9]{4,}""")

        fun normalized(text: String): String =
            Normalizer.normalize(text, Normalizer.Form.NFKC).replace(spaces, "").lowercase(Locale.ROOT)

        fun masked(text: String): String = sensitiveDigits.replace(text) {
            if (it.value.length < 7) "••••" else "••••" + it.value.takeLast(4)
        }

        fun insuranceStem(store: String): String? {
            val match = insurer.matchEntire(normalized(store).replace(separators, "")) ?: return null
            return when (val stem = match.groupValues[1]) {
                "삼성화재" -> "삼성화"
                "현대해상" -> "현대해"
                "흥국화재" -> "흥국화"
                else -> stem
            }
        }

        /** 월만 변하는 회선 표기와 숫자가 없는 표기를 함께 지원한다. 세 달 모두 같은 해석이어야 한다. */
        fun choices(store: String, date: LocalDate): List<FixedChargePattern> {
            val name = normalized(store).trimEnd('_', '-')
            if (name.isBlank() || name.none(Char::isLetter)) return emptyList()
            val compact = name.replace(separators, "")
            insuranceStem(compact)?.let { stem ->
                return listOf(FixedChargePattern(stem, stem, Kind.INSURANCE))
            }
            val carrier = phone.matchEntire(compact)
            if (carrier != null) {
                val (prefix, service, digits, month) = carrier.destructured
                val stem = prefix + service
                val display = prefix.uppercase(Locale.ROOT) + service
                val variants = mutableListOf<FixedChargePattern>()
                fun add(number: String, offset: Int?) {
                    if (number.isNotEmpty() && number.length !in 7..11) return
                    val label = if (number.isEmpty()) display else display + " " + masked(number)
                    variants.add(FixedChargePattern(stem + number, label, Kind.TELECOM, offset))
                }
                if (month.isEmpty()) add(digits, null)
                for (offset in 0..1) {
                    val billing = YearMonth.from(date).minusMonths(offset.toLong())
                    for (code in monthCodes(billing, month.isNotEmpty())) {
                        if (digits.endsWith(code)) add(digits.dropLast(code.length), offset)
                    }
                }
                return variants.distinctBy { it.key to it.monthOffset }
            }
            val kind = when {
                subscription.containsMatchIn(compact) -> Kind.SUBSCRIPTION
                ordinary.containsMatchIn(compact) -> return emptyList()
                household.containsMatchIn(compact) -> Kind.MANAGEMENT
                "보험" in compact -> Kind.INSURANCE
                bill.containsMatchIn(compact) -> Kind.BILL
                else -> Kind.OTHER
            }
            // 모르는 가게의 숫자와 지점명은 임의로 잘라서 합치지 않는다.
            if (kind == Kind.OTHER) return listOf(FixedChargePattern(name, masked(store.trim()), kind))
            val tail = datedBill.find(compact)
            if (tail != null) {
                for (offset in 0..1) {
                    val month = YearMonth.from(date).minusMonths(offset.toLong())
                    if (tail.groupValues[1] in monthCodes(month, true)) {
                        val base = compact.take(tail.range.first)
                        return listOf(FixedChargePattern(base, masked(base), kind, offset))
                    }
                }
            }
            return listOf(FixedChargePattern(compact, masked(store.trim()), kind))
        }

        private fun monthCodes(month: YearMonth, explicit: Boolean): Set<String> {
            val mm = month.monthValue.toString().padStart(2, '0')
            val year = month.year.toString()
            return setOf(year + mm, year.takeLast(2) + mm, mm, if (explicit) month.monthValue.toString() else mm)
        }

        fun billingDay(dates: List<LocalDate>): Int? {
            if (dates.all { it.dayOfMonth == it.lengthOfMonth() }) return 31
            return dates.map { it.dayOfMonth }.distinct().firstOrNull { day ->
                dates.all { isBillingDate(it, day) }
            }
        }

        fun isBillingDate(date: LocalDate, day: Int): Boolean {
            val expected = date.withDayOfMonth(day.coerceAtMost(date.lengthOfMonth()))
            if (date == expected) return true
            return when (expected.dayOfWeek) {
                DayOfWeek.SATURDAY -> date == expected.plusDays(2)
                DayOfWeek.SUNDAY -> date == expected.plusDays(1)
                else -> false
            }
        }
    }
}

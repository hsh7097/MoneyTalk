package com.sanha.moneytalk.feature.home.ui

import android.os.Build
import androidx.room.withTransaction
import androidx.test.platform.app.InstrumentationRegistry
import com.sanha.moneytalk.core.database.entity.ExpenseEntity
import com.sanha.moneytalk.core.database.entity.IncomeEntity
import com.sanha.moneytalk.core.notification.NotificationTestDependencies
import com.sanha.moneytalk.core.util.DateUtils
import dagger.hilt.android.EntryPointAccessors
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue
import org.junit.Test

/** 수동 화면 검수용. 빈 테스트 에뮬레이터에서 명시적으로 선택한 경우만 실행한다. */
class HomePreviewFixture {
    @Test fun seed() = runBlocking<Unit>(Dispatchers.IO) {
        assumeTrue(InstrumentationRegistry.getArguments().getString("home_fixture") == "synthetic")
        check(Build.MODEL.startsWith("sdk_gphone"))
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val entry = EntryPointAccessors.fromApplication(context, NotificationTestDependencies::class.java)
        val db = entry.database()
        val settings = entry.settings()
        val zone = ZoneId.systemDefault()
        val today = LocalDate.now(zone)
        val start = today.withDayOfMonth(19).let { if (it > today) it.minusMonths(1) else it }
        val rows = mutableListOf<ExpenseEntity>()
        fun add(date: LocalDate, name: String, category: String, amount: Int, hour: Int = 9, fixed: Boolean = false) {
            rows += ExpenseEntity(
                amount = amount, storeName = name, category = category, cardName = "테스트카드",
                dateTime = date.atTime(hour, 15).atZone(zone).toInstant().toEpochMilli(), isFixed = fixed,
                smsId = "home-qa-" + rows.size, originalSms = ""
            )
        }
        val previous = start.minusMonths(1)
        for ((day, amount) in listOf(0 to 72_000, 2 to 135_500, 4 to 35_800, 6 to 83_000,
            10 to 27_000, 15 to 62_800, 16 to 182_000, 21 to 58_000, 24 to 21_900, 27 to 123_000)) {
            add(previous.plusDays(day.toLong()), "이전 달 구매", "쇼핑", amount)
        }
        for (month in 1L..3L) {
            add(start.plusDays(10).minusMonths(month), "정기 구독", "구독", 14_500, fixed = true)
            add(start.plusDays(13).minusMonths(month), "통신비", "통신", 54_000, fixed = true)
        }
        if (start < today) add(start, "한빛식당", "식비", 38_500)
        if (start.plusDays(1) < today) add(start.plusDays(1), "의류", "쇼핑", 76_000)
        if (start.plusDays(3) < today) add(start.plusDays(3), "정기권", "교통", 52_000)
        if (start.plusDays(4) < today) add(start.plusDays(4), "한강식당", "식비", 56_000)
        if (start.plusDays(6) < today) add(start.plusDays(6), "모퉁이서점", "문화생활", 16_800)
        add(today, "지하철", "교통", 1_500, 8)
        add(today, "오후 커피", "카페", 4_500, 10)
        add(today, "늘봄 온라인스토어_주식회사 좋은생활 강남점", "쇼핑", 22_800, 12)
        add(today, "소담키친", "식비", 12_800, 13)
        db.withTransaction {
            check(db.expenseDao().getAllExpensesOnce().isEmpty() && db.incomeDao().getIncomesForBackup().isEmpty())
            db.expenseDao().insertAll(rows)
            db.incomeDao().insert(IncomeEntity(
                amount = 3_200_000, type = "급여", description = "가상 급여", isRecurring = false,
                dateTime = start.atStartOfDay(zone).toInstant().toEpochMilli(), smsId = "home-qa-income", category = "급여"
            ))
        }
        settings.saveMonthStartDay(19)
        settings.setOnboardingCompleted(alertsIntroduced = true)
        settings.saveLastSyncTime(System.currentTimeMillis())
        listOf("home", "history").forEach { settings.setScreenOnboardingSeen(it) }
        val (year, month) = DateUtils.getEffectiveCurrentMonth(19)
        for (offset in 0L..3L) settings.addSyncedMonth(YearMonth.of(year, month).minusMonths(offset).toString())
    }
}

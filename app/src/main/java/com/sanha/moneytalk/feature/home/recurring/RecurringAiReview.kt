package com.sanha.moneytalk.feature.home.recurring

import com.sanha.moneytalk.core.model.Category
import com.sanha.moneytalk.core.recurring.FixedChargePattern
import com.sanha.moneytalk.core.recurring.RecurringSettings
import com.sanha.moneytalk.core.recurring.RecurringSuggestion
import kotlinx.coroutines.flow.first

/** 로컬 분류가 없을 때만, 동의 이후 이름별 한 번으로 제한한다. 재수집과 화면 재진입에도 유지한다. */
internal suspend fun reviewRecurringOnce(
    suggestions: List<RecurringSuggestion>,
    settings: RecurringSettings,
    savedCategory: suspend (String) -> String?,
    ready: suspend () -> Boolean,
    classify: suspend (List<String>, suspend () -> Boolean) -> Map<String, String>
) {
    val options = settings.options.first()
    if (!options.aiEnabled) return
    val names = options.visible(suggestions).filter { options.decision(it) == null }
        .mapNotNull { it.reviewName }.distinctBy(FixedChargePattern::normalized)
    if (names.isEmpty()) return
    val pending = names.filter {
        val category = savedCategory(it)
        category.isNullOrBlank() || category == Category.ETC.displayName || category == Category.UNCLASSIFIED.displayName
    }
    if (pending.isEmpty() || !settings.isApproved() || !ready()) return
    for (batch in pending.chunked(13)) {
        val fresh = settings.reserve(batch)
        if (fresh.isEmpty() || !settings.isApproved()) continue
        val response = classify(fresh, settings::isApproved).filterKeys { it in fresh }
        settings.record(response)
        if (response.isEmpty()) break
    }
}

package com.sanha.moneytalk.feature.spendingalert

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import kotlinx.coroutines.flow.first

/** 단말 전용 설정. 선택 목록은 기준을 바꿔도 유지하고, 빈 목록은 전체로 해석한다. */
class SpendingAlertSettings internal constructor(private val store: DataStore<Preferences>) {
    private val enabled = booleanPreferencesKey("spending_alert_enabled")
    private val byStore = booleanPreferencesKey("spending_alert_by_store")
    private val categories = stringSetPreferencesKey("spending_alert_categories")
    private val merchants = stringSetPreferencesKey("spending_alert_merchants")
    private val fixed = booleanPreferencesKey("spending_alert_skip_fixed")
    private val minimum = intPreferencesKey("spending_alert_minimum")
    private val animated = booleanPreferencesKey("spending_alert_animated")
    private val metrics = stringPreferencesKey("spending_alert_metrics")
    private val waiting = stringSetPreferencesKey("spending_alert_waiting_expenses")
    private val cardDismissed = booleanPreferencesKey("spending_alert_card_dismissed")

    internal suspend fun isCardDismissed() = store.data.first()[cardDismissed] == true

    internal suspend fun dismissCard() {
        store.edit { it[cardDismissed] = true }
    }

    /** 체험에서 켤 때는 기존 필터, 표시 방식과 대기 중인 결제를 그대로 둔다. */
    internal suspend fun enableFromTrial() {
        store.edit { it[enabled] = true }
    }

    internal suspend fun waitingIds(): Set<Long> =
        store.data.first()[waiting].orEmpty().mapNotNull(String::toLongOrNull).toSet()

    internal suspend fun queue(id: Long) {
        store.edit { prefs ->
            if (prefs[enabled] == true) prefs[waiting] = prefs[waiting].orEmpty() + id.toString()
        }
    }

    internal suspend fun remove(ids: Set<Long>) {
        if (ids.isEmpty()) return
        store.edit { it[waiting] = it[waiting].orEmpty() - ids.map(Long::toString).toSet() }
    }

    suspend fun read(): SpendingAlertOptions = store.data.first().let {
        SpendingAlertOptions(
            enabled = it[enabled] == true,
            basis = if (it[byStore] == true) SpendingBasis.MERCHANT else SpendingBasis.CATEGORY,
            categories = it[categories].orEmpty(),
            merchants = it[merchants].orEmpty(),
            excludeFixed = it[fixed] == true,
            minimumAmount = it[minimum] ?: 0,
            animated = it[animated] != false,
            metrics = SpendingMetrics.entries.firstOrNull { mode -> mode.name == it[metrics] } ?: SpendingMetrics.BOTH
        )
    }

    suspend fun save(options: SpendingAlertOptions) {
        store.edit {
            it[enabled] = options.enabled
            it[byStore] = options.basis == SpendingBasis.MERCHANT
            it[categories] = options.categories
            it[merchants] = options.merchants
            it[fixed] = options.excludeFixed
            it[minimum] = options.minimumAmount
            it[animated] = options.animated
            it[metrics] = options.metrics.name
            if (!options.enabled) it.remove(waiting)
        }
    }
}

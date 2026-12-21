package com.sanha.moneytalk.core.recurring

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringSetPreferencesKey
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.sanha.moneytalk.core.database.entity.ExpenseEntity
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import java.io.IOException
import java.time.Instant
import java.time.ZoneId

data class ActiveFixedRule(val rule: FixedPhraseRule, val since: Long)

data class RecurringOptions(
    val aiEnabled: Boolean = false,
    val hidden: Set<String> = emptySet(),
    val rules: List<ActiveFixedRule> = emptyList(),
    val decisions: Map<String, String> = emptyMap()
) {
    fun visible(items: List<RecurringSuggestion>) = items.filterNot { item ->
        item.rule.id in hidden || rules.any { it.rule.id == item.rule.id }
    }

    fun decision(item: RecurringSuggestion): String? = item.reviewName?.let { decisions[reviewKey(it)] }

    companion object {
        internal fun reviewKey(name: String) = FixedPhraseRule.digest(FixedChargePattern.normalized(name))
    }
}

/** 장부와 분리한 기기 내 동의와 추천 설정. 원문·회선·거래 ID를 저장하지 않는다. */
class RecurringSettings internal constructor(private val store: DataStore<Preferences>) {
    private val consent = booleanPreferencesKey("fixed_review_consent_v1")
    private val hidden = stringSetPreferencesKey("fixed_review_hidden")
    private val active = stringSetPreferencesKey("fixed_review_rules")
    private val classified = stringSetPreferencesKey("fixed_review_decisions")
    val options = store.data.map { prefs ->
        RecurringOptions(
            prefs[consent] == true,
            prefs[hidden].orEmpty(),
            prefs[active].orEmpty().mapNotNull(::decode),
            prefs[classified].orEmpty().associate { it.substringBefore(':') to it.substringAfter(':') }
        )
    }.distinctUntilChanged()

    suspend fun approveAi(enabled: Boolean) {
        store.edit { it[consent] = enabled }
    }

    suspend fun isApproved() = store.data.first()[consent] == true

    /** 모델을 호출하기 전에 예약한다. 중복 실행이나 응답 유실이 추가 청구로 이어지지 않는다. */
    internal suspend fun reserve(names: List<String>): List<String> {
        val fresh = mutableListOf<String>()
        store.edit { prefs ->
            if (prefs[consent] != true) return@edit
            val seen = prefs[classified].orEmpty().mapTo(mutableSetOf()) { it.substringBefore(':') }
            val pending = mutableSetOf<String>()
            for (name in names) {
                val key = RecurringOptions.reviewKey(name)
                if (seen.add(key)) {
                    fresh.add(name)
                    pending.add("$key:")
                }
            }
            if (pending.isNotEmpty()) prefs[classified] = prefs[classified].orEmpty() + pending
        }
        return fresh
    }

    internal suspend fun record(results: Map<String, String>) {
        if (results.isEmpty()) return
        store.edit { prefs ->
            if (prefs[consent] != true) return@edit
            val decisions = prefs[classified].orEmpty().toMutableSet()
            results.forEach { (name, category) ->
                val key = RecurringOptions.reviewKey(name)
                if (decisions.remove("$key:")) decisions.add("$key:$category")
            }
            prefs[classified] = decisions
        }
    }

    suspend fun dismiss(id: String?) {
        store.edit { prefs ->
            if (id == null) prefs.remove(hidden) else prefs[hidden] = prefs[hidden].orEmpty() + id
        }
    }

    suspend fun activate(rule: FixedPhraseRule, since: Long) {
        val encoded = JsonObject().apply {
            addProperty("key", rule.key)
            addProperty("card", rule.card)
            addProperty("label", rule.label)
            addProperty("day", rule.day)
            addProperty("since", since)
            rule.amount?.let { addProperty("amount", it) }
        }.toString()
        store.edit { prefs ->
            prefs[active] = prefs[active].orEmpty().filterNot { decode(it)?.rule?.id == rule.id }.toSet() + encoded
        }
    }

    suspend fun deactivate(id: String) {
        store.edit { prefs -> prefs[active] = prefs[active].orEmpty().filterNot { decode(it)?.rule?.id == id }.toSet() }
    }

    /** 새로 들어온 결제에 적용한다. 사용자가 직접 수정한 내역과 과거 재수집 내역은 건드리지 않는다. */
    internal suspend fun rulesForIngestion(): List<ActiveFixedRule> = try {
        store.data.first()[active].orEmpty().mapNotNull(::decode)
    } catch (_: IOException) {
        // 설정을 읽지 못해도 문자 거래 자체는 저장해야 한다.
        emptyList()
    }

    suspend fun clear() {
        store.edit { prefs ->
            prefs.remove(consent)
            prefs.remove(hidden)
            prefs.remove(active)
            prefs.remove(classified)
        }
    }

    private fun decode(encoded: String): ActiveFixedRule? = runCatching {
        val o = JsonParser.parseString(encoded).asJsonObject
        val rule = FixedPhraseRule(
            o["key"].asString, o["label"].asString, o["card"].asString, o["day"].asInt,
            o["amount"]?.asInt
        )
        require(rule.day in 1..31)
        ActiveFixedRule(rule, o["since"].asLong)
    }.getOrNull()
}

internal fun ExpenseEntity.withRecurringRule(rules: List<ActiveFixedRule>): ExpenseEntity {
    if (isFixed || rules.isEmpty()) return this
    val date = Instant.ofEpochMilli(dateTime).atZone(ZoneId.systemDefault()).toLocalDate()
    return if (rules.any { dateTime > it.since && it.rule.matches(this, date) }) copy(isFixed = true) else this
}

package com.sanha.moneytalk.feature.home.recurring

import android.content.Context
import com.sanha.moneytalk.R
import com.sanha.moneytalk.core.database.OwnedCardRepository
import com.sanha.moneytalk.core.database.SmsExclusionRepository
import com.sanha.moneytalk.core.datastore.SettingsDataStore
import com.sanha.moneytalk.core.firebase.PlayAiConsent
import com.sanha.moneytalk.core.recurring.RecurringOptions
import com.sanha.moneytalk.core.recurring.RecurringSuggestion
import com.sanha.moneytalk.core.refund.VisibleTransactions
import com.sanha.moneytalk.feature.home.data.LunaCategoryRepository
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import java.time.Instant
import java.time.ZoneId
import javax.inject.Inject

data class FixedReviewState(
    val options: RecurringOptions = RecurringOptions(),
    val canUseAi: Boolean = false,
    val checking: Boolean = false
)

sealed interface FixedReviewAction {
    data class Confirm(val suggestion: RecurringSuggestion, val ids: Set<Long>, val future: Boolean) : FixedReviewAction
    data class AutoCheck(val enabled: Boolean) : FixedReviewAction
    data class Hide(val id: String?) : FixedReviewAction
    data class StopRule(val id: String) : FixedReviewAction
}

/** 화면을 다시 그릴 때는 요청하지 않는다. 새 후보 또는 동의 변경만 검토한다. */
class FixedReviewController @Inject constructor(
    @ApplicationContext private val context: Context,
    settings: SettingsDataStore,
    private val candidates: RecurringSuggestionRepository,
    private val luna: LunaCategoryRepository,
    private val exclusions: SmsExclusionRepository,
    private val cards: OwnedCardRepository
) {
    private val preferences = settings.recurring
    private val checking = MutableStateFlow(false)
    private val saving = Mutex()
    private val messages = MutableSharedFlow<Int>(extraBufferCapacity = 1)
    val notices = messages.asSharedFlow()
    val state = combine(preferences.options, checking) { options, running ->
        FixedReviewState(options, PlayAiConsent.useOpenAi(context), running)
    }

    suspend fun observe(suggestions: Flow<List<RecurringSuggestion>>) {
        val permission = preferences.options.map { it.aiEnabled }.distinctUntilChanged()
        combine(suggestions.distinctUntilChanged(), permission) { items, enabled ->
            if (enabled) items else emptyList()
        }.collect { items ->
            if (items.none { it.reviewName != null } || !PlayAiConsent.useOpenAi(context)) return@collect
            try {
                checking.value = true
                reviewRecurringOnce(
                    items, preferences, candidates::savedCategory, luna::hasApiKey, luna::reviewRecurringStores
                )
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                messages.tryEmit(R.string.fixed_review_ai_wait)
            } finally {
                checking.value = false
            }
        }
    }

    suspend fun dispatch(action: FixedReviewAction) {
        if (!saving.tryLock()) return
        try {
            when (action) {
                is FixedReviewAction.AutoCheck -> if (!action.enabled || PlayAiConsent.useOpenAi(context)) {
                    preferences.approveAi(action.enabled)
                } else messages.tryEmit(R.string.fixed_review_ai_needed)
                is FixedReviewAction.Hide -> preferences.dismiss(action.id)
                is FixedReviewAction.StopRule -> preferences.deactivate(action.id)
                is FixedReviewAction.Confirm -> commitSelection(action)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            messages.tryEmit(R.string.fixed_review_failed)
        } finally {
            saving.unlock()
        }
    }

    private suspend fun commitSelection(action: FixedReviewAction.Confirm) {
        val visible = VisibleTransactions.load(exclusions, cards)
        val now = Instant.now()
        if (!candidates.save(action.suggestion, action.ids, visible, now, ZoneId.systemDefault())) {
            messages.tryEmit(R.string.fixed_review_changed)
            return
        }
        if (action.future) {
            try {
                preferences.activate(action.suggestion.rule, now.toEpochMilli())
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                messages.tryEmit(R.string.fixed_review_rule_failed)
                return
            }
        }
        messages.tryEmit(R.string.fixed_review_success)
    }
}

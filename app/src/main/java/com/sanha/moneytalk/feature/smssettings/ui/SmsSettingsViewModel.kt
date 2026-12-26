package com.sanha.moneytalk.feature.smssettings.ui

import androidx.compose.runtime.Stable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.sanha.moneytalk.core.database.OwnedCardRepository
import com.sanha.moneytalk.core.database.SmsBlockedSenderRepository
import com.sanha.moneytalk.core.database.SmsExclusionRepository
import com.sanha.moneytalk.core.database.SyncCoverageRepository
import com.sanha.moneytalk.core.database.entity.OwnedCardEntity
import com.sanha.moneytalk.core.database.entity.SmsBlockedSenderEntity
import com.sanha.moneytalk.core.database.entity.SmsExclusionKeywordEntity
import com.sanha.moneytalk.core.datastore.SettingsDataStore
import com.sanha.moneytalk.core.sync.SyncCoveragePagePolicy
import com.sanha.moneytalk.core.ui.component.MonthPagerUtils
import com.sanha.moneytalk.core.util.DataRefreshEvent
import com.sanha.moneytalk.feature.review.ReviewPeriod
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

@Stable
data class SmsSettingsUiState(
    val exclusionKeywords: List<SmsExclusionKeywordEntity> = emptyList(),
    val blockedSenders: List<SmsBlockedSenderEntity> = emptyList(),
    val ownedCards: List<OwnedCardEntity> = emptyList(),
    val monthStartDay: Int = 1,
    val lastSyncTime: Long = 0L
)

@HiltViewModel
class SmsSettingsViewModel @Inject constructor(
    private val smsExclusionRepository: SmsExclusionRepository,
    private val smsBlockedSenderRepository: SmsBlockedSenderRepository,
    private val ownedCardRepository: OwnedCardRepository,
    private val settingsDataStore: SettingsDataStore,
    private val coverage: SyncCoverageRepository,
    private val pagePolicy: SyncCoveragePagePolicy,
    private val dataRefreshEvent: DataRefreshEvent
) : ViewModel() {

    private val _uiState = MutableStateFlow(SmsSettingsUiState())
    val uiState: StateFlow<SmsSettingsUiState> = _uiState.asStateFlow()

    init {
        observeBlockedSenders()
        observeOwnedCards()
        observeLastSyncTime()
        viewModelScope.launch {
            settingsDataStore.monthStartDayFlow.collect { day -> _uiState.update { it.copy(monthStartDay = day) } }
        }
        loadExclusionKeywords()
    }

    /** 홈에서 확인할 수 있던 기간과 동일하게 이번 달 또는 수집이 끝난 월만 대조한다. */
    @Suppress("DEPRECATION")
    suspend fun reviewPeriod(page: Int, startDay: Int): ReviewPeriod {
        val (year, month) = MonthPagerUtils.pageToYearMonth(page)
        val available = page == MonthPagerUtils.getPageCount(startDay) - 1 ||
            pagePolicy.isMonthSynced(
                year, month, startDay, settingsDataStore.fullSyncUnlockedFlow.first(),
                settingsDataStore.syncedMonthsFlow.first(), coverage.coverageFlow.first()
            )
        return ReviewPeriod.month(year, month, startDay, allowScan = available)
    }

    fun requestSmsAnalysisUpdate() {
        dataRefreshEvent.emit(DataRefreshEvent.RefreshType.SMS_RECEIVED)
    }

    fun addExclusionKeyword(keyword: String) {
        viewModelScope.launch {
            val added = smsExclusionRepository.addKeyword(keyword, source = "user")
            if (added) {
                loadExclusionKeywords()
                dataRefreshEvent.emit(DataRefreshEvent.RefreshType.CATEGORY_UPDATED)
            }
        }
    }

    fun removeExclusionKeyword(keyword: String) {
        viewModelScope.launch {
            val deleted = smsExclusionRepository.removeKeyword(keyword)
            if (deleted > 0) {
                loadExclusionKeywords()
                dataRefreshEvent.emit(DataRefreshEvent.RefreshType.CATEGORY_UPDATED)
            }
        }
    }

    fun addBlockedSender(address: String) {
        viewModelScope.launch {
            smsBlockedSenderRepository.addBlockedSender(address)
        }
    }

    fun removeBlockedSender(address: String) {
        viewModelScope.launch {
            smsBlockedSenderRepository.removeBlockedSender(address)
        }
    }

    fun addExcludedCard(cardName: String) {
        viewModelScope.launch {
            val added = ownedCardRepository.addManualCard(cardName, isOwned = false)
            if (added) {
                dataRefreshEvent.emit(DataRefreshEvent.RefreshType.OWNED_CARD_UPDATED)
            }
        }
    }

    fun updateCardExclusion(cardName: String, excluded: Boolean) {
        viewModelScope.launch {
            ownedCardRepository.updateOwnership(cardName, isOwned = !excluded)
            dataRefreshEvent.emit(DataRefreshEvent.RefreshType.OWNED_CARD_UPDATED)
        }
    }

    private fun observeBlockedSenders() {
        viewModelScope.launch {
            smsBlockedSenderRepository.observeBlockedSenders().collect { senders ->
                _uiState.update { it.copy(blockedSenders = senders) }
            }
        }
    }

    private fun observeOwnedCards() {
        viewModelScope.launch {
            ownedCardRepository.getAllCards().collect { cards ->
                _uiState.update { it.copy(ownedCards = cards) }
            }
        }
    }

    private fun loadExclusionKeywords() {
        viewModelScope.launch {
            val keywords = smsExclusionRepository.getAllKeywords()
            _uiState.update { it.copy(exclusionKeywords = keywords) }
        }
    }

    private fun observeLastSyncTime() {
        viewModelScope.launch {
            settingsDataStore.lastSyncTimeFlow.collect { lastSyncTime ->
                _uiState.update { it.copy(lastSyncTime = lastSyncTime) }
            }
        }
    }
}

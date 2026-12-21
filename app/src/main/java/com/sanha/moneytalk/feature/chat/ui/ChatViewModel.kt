package com.sanha.moneytalk.feature.chat.ui

import com.sanha.moneytalk.core.util.MoneyTalkLogger
import android.app.Activity
import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.sanha.moneytalk.R
import com.sanha.moneytalk.core.ad.RewardAdManager
import com.sanha.moneytalk.core.database.dao.ChatDao
import com.sanha.moneytalk.core.database.entity.ChatSessionEntity
import com.sanha.moneytalk.core.datastore.SettingsDataStore
import com.sanha.moneytalk.core.firebase.AnalyticsEvent
import com.sanha.moneytalk.core.firebase.AnalyticsHelper
import com.sanha.moneytalk.core.firebase.FirebaseAiRateLimitPolicy
import com.sanha.moneytalk.core.util.ChatContextBuilder
import com.sanha.moneytalk.core.util.ChatCreditPolicy
import com.sanha.moneytalk.core.util.LocalChatQueryRouter
import com.sanha.moneytalk.core.util.LocalChatQueryRoute
import com.sanha.moneytalk.core.util.LocalChatQueryType
import com.sanha.moneytalk.core.util.QueryResult
import com.sanha.moneytalk.feature.chat.data.ChatRepository
import com.sanha.moneytalk.feature.chat.data.ChatIncomeContextPolicy
import com.sanha.moneytalk.feature.chat.data.GeminiRepository
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import com.sanha.moneytalk.feature.chat.data.ChatQueryExecutor
import com.sanha.moneytalk.feature.chat.data.ChatActionExecutor
import com.sanha.moneytalk.feature.chat.data.ChatMessageObserver

@HiltViewModel
class ChatViewModel @Inject constructor(
    @ApplicationContext private val appContext: Context,
    private val geminiRepository: GeminiRepository,
    private val chatRepository: ChatRepository,
    private val chatDao: ChatDao,
    private val settingsDataStore: SettingsDataStore,
    private val rewardAdManager: RewardAdManager,
    private val analyticsHelper: AnalyticsHelper,
    private val queryExecutor: ChatQueryExecutor,
    private val actionExecutor: ChatActionExecutor,
    private val messageObserver: ChatMessageObserver
) : ViewModel() {

    private val _uiState = MutableStateFlow(ChatUiState())
    val uiState: StateFlow<ChatUiState> = _uiState.asStateFlow()

    /** sendMessage 동시 호출 방지용 Mutex */
    private val sendMutex = Mutex()

    private class CreditRefundGuard(val amount: Int) {
        private val refunded = AtomicBoolean(false)

        suspend fun refundOnce(
            sessionId: Long?,
            refund: suspend (amount: Int, sessionId: Long?) -> Unit
        ) {
            if (amount <= 0) return
            if (refunded.compareAndSet(false, true)) {
                refund(amount, sessionId)
            }
        }
    }

    /** 재시도를 위한 마지막 사용자 메시지 저장 */
    private var lastUserMessage: String? = null

    init {
        loadSessions()
        observeCurrentSessionMessages()
        checkApiKey()
    }

    private var watchingCredits = false

    private fun prepareChat() {
        if (!watchingCredits) {
            watchingCredits = true
            observeRewardAdState()
        }
    }

    /** 채팅방 내부로 진입 */
    fun enterChatRoom(sessionId: Long) {
        prepareChat()
        _uiState.update {
            // 다른 채팅방으로 진입하면 로딩 표시 해제 (로딩 중인 세션이 아닌 경우)
            val showLoading = it.loadingSessionId == sessionId
            it.copy(
                currentSessionId = sessionId, roomGeneration = it.roomGeneration + 1,
                messages = emptyList(), changePlan = null, onlineRequest = null, apiUnavailable = false,
                showRewardAdDialog = false, pendingMessage = null, pendingCreditCost = 0,
                isInChatRoom = true, showSessionList = false,
                isLoading = showLoading,
                canRetry = false
            )
        }
    }

    fun exitChatRoom() {
        _uiState.update {
            it.copy(
                isInChatRoom = false, currentSessionId = null, messages = emptyList(),
                onlineRequest = null, apiUnavailable = false, canRetry = false, changePlan = null,
                isLoading = false, showRewardAdDialog = false, pendingMessage = null, pendingCreditCost = 0
            )
        }
    }

    private fun loadSessions() {
        viewModelScope.launch {
            chatDao.getConversationHistory()
                .collect { sessions ->
                    val sessionList = sessions.map { session ->
                        ChatSession(
                            id = session.id,
                            title = session.title,
                            createdAt = session.createdAt,
                            updatedAt = session.updatedAt
                        )
                    }

                    _uiState.update { it.copy(sessions = sessionList) }
                }
        }
    }

    private fun observeCurrentSessionMessages() {
        viewModelScope.launch {
            messageObserver.observe(uiState.map { it.currentSessionId })
                .collect { snapshot ->
                    _uiState.update {
                        // 방 전환 직전 큐에 들어온 이전 방의 결과도 표시하지 않는다.
                        if (it.currentSessionId != snapshot.sessionId) return@update it
                        it.copy(
                            messages = snapshot.messages.map { chat ->
                                ChatMessage(
                                    id = chat.id,
                                    content = chat.message,
                                    isUser = chat.isUser,
                                    timestamp = chat.timestamp
                                )
                            }
                        )
                    }
                }
        }
    }

    fun selectSession(sessionId: Long) = enterChatRoom(sessionId)

    /** 첫 질문을 실제로 보낼 때만 방을 저장한다. */
    fun createNewSession() {
        prepareChat()
        _uiState.update {
            it.copy(
                currentSessionId = null, roomGeneration = it.roomGeneration + 1,
                messages = emptyList(), showSessionList = false, changePlan = null,
                onlineRequest = null, apiUnavailable = false, showRewardAdDialog = false,
                pendingMessage = null, pendingCreditCost = 0,
                isInChatRoom = true, isLoading = false, canRetry = false
            )
        }
    }

    fun deleteSession(sessionId: Long) {
        viewModelScope.launch(Dispatchers.IO) {
            chatDao.deleteSessionById(sessionId)
        }
    }

    fun toggleSessionList() {
        _uiState.update { it.copy(showSessionList = !it.showSessionList) }
    }

    fun hideSessionList() {
        _uiState.update { it.copy(showSessionList = false) }
    }

    private fun checkApiKey() {
        viewModelScope.launch {
            val hasKey = withContext(Dispatchers.IO) { geminiRepository.hasApiKey() }
            _uiState.update { it.copy(hasApiKey = hasKey) }
        }
    }

    /**
     * 리워드 광고 관련 상태 감시
     * - AI 크레딧 잔액 Flow 수집
     * - PremiumConfig의 credit_ad_enable/reward_ad_enabled 변경 시 광고 프리로드
     */
    private fun observeRewardAdState() {
        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                rewardAdManager.prepareCreditBalance()
            }
            rewardAdManager.rewardChatRemainingFlow.collect { remaining ->
                _uiState.update { it.copy(rewardChatRemaining = remaining) }
            }
        }
        viewModelScope.launch {
            rewardAdManager.isCreditRewardAdEnabledFlow.collect { isRewardAdEnabled ->
                val hasKey = withContext(Dispatchers.IO) { geminiRepository.hasApiKey() }
                _uiState.update {
                    it.copy(
                        isRewardAdEnabled = isRewardAdEnabled,
                        hasApiKey = hasKey
                    )
                }
                if (isRewardAdEnabled) {
                    rewardAdManager.preloadCreditAd()
                }
            }
        }
    }

    /**
     * 리워드 광고 시청 완료 처리
     * AI 크레딧 충전 후 대기 중인 메시지를 자동 전송합니다.
     */
    private fun onRewardAdWatched(generation: Long, question: String) {
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) { rewardAdManager.addRewardChats() }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                if (_uiState.value.roomGeneration == generation) onRewardAdDismissed()
                showProcessingError()
                return@launch
            }
            val room = _uiState.value
            if (!room.isInChatRoom || room.roomGeneration != generation || room.pendingMessage != question) {
                return@launch
            }
            onRewardAdDismissed()
            sendConfirmed(question)
        }
    }

    /** 리워드 광고 다이얼로그 닫기 (광고 시청 안 함) */
    fun onRewardAdDismissed() {
        _uiState.update {
            it.copy(
                showRewardAdDialog = false,
                pendingMessage = null,
                pendingCreditCost = 0
            )
        }
    }

    /**
     * Activity에서 리워드 광고 표시
     */
    fun showRewardAd(activity: Activity) {
        val room = _uiState.value
        val question = room.pendingMessage ?: return
        rewardAdManager.showCreditAd(
            activity = activity,
            onRewarded = { onRewardAdWatched(room.roomGeneration, question) },
            onFailed = {
                if (_uiState.value.roomGeneration == room.roomGeneration) onRewardAdDismissed()
            }
        )
    }

    /** 리워드 1회 시청 시 충전되는 AI 크레딧 */
    fun getRewardChatCount(): Int = rewardAdManager.getRewardChatCount()

    fun sendMessage(message: String) {
        if (message.isBlank() || sendMutex.isLocked || !_uiState.value.isInChatRoom) return
        val route = LocalChatQueryRouter.tryRoute(message)
        if (route != null) {
            sendConfirmed(message, route)
        } else if (!_uiState.value.hasApiKey) {
            _uiState.update { it.copy(apiUnavailable = true) }
        } else {
            _uiState.update { it.copy(onlineRequest = message) }
        }
    }

    fun dismissOnlineRequest() {
        _uiState.update { it.copy(onlineRequest = null, apiUnavailable = false) }
    }

    fun confirmOnlineRequest() {
        val message = _uiState.value.onlineRequest ?: return
        dismissOnlineRequest()
        sendConfirmed(message)
    }

    private fun sendConfirmed(message: String, route: LocalChatQueryRoute? = null) {
        val room = _uiState.value
        if (!room.isInChatRoom) return
        val target = room.currentSessionId
        fun sameRoom() = uiState.value.let { it.isInChatRoom && it.roomGeneration == room.roomGeneration }
        viewModelScope.launch {
            if (!sendMutex.tryLock()) return@launch
            try {
                analyticsHelper.logClick(AnalyticsEvent.SCREEN_CHAT, AnalyticsEvent.CLICK_SEND_CHAT)
                if (!sameRoom()) return@launch
                val decision = ChatCreditPolicy.estimate(message)
                val charge = if (route != null) 0 else withContext(NonCancellable) {
                    withContext(Dispatchers.IO) {
                        rewardAdManager.consumeRewardChat(decision.cost, room.isRewardAdEnabled)
                    }
                }
                if (charge == null) {
                    if (!sameRoom()) return@launch
                    if (room.isRewardAdEnabled) showRewardAdDialog(message, decision.cost)
                    else _uiState.update { it.copy(onlineRequest = message, isRewardAdEnabled = true) }
                    return@launch
                }
                val guard = CreditRefundGuard(charge)
                suspend fun restoreCredits() = withContext(NonCancellable) {
                    guard.refundOnce(target, ::refundChargedCredits)
                }
                try {
                    if (!sameRoom()) {
                        restoreCredits()
                        return@launch
                    }
                    lastUserMessage = message
                    _uiState.update { it.copy(canRetry = false) }
                    val completed = withTimeoutOrNull(90_000L) {
                        processSendMessage(message, guard, target, route, room.roomGeneration)
                    }
                    if (completed == null) {
                        restoreCredits()
                        _uiState.update {
                            it.copy(isLoading = false, loadingSessionId = null, canRetry = sameRoom())
                        }
                    }
                } catch (cancel: CancellationException) {
                    restoreCredits()
                    throw cancel
                } catch (_: Exception) {
                    restoreCredits()
                    _uiState.update { it.copy(isLoading = false, loadingSessionId = null, canRetry = sameRoom()) }
                }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                _uiState.update { it.copy(isLoading = false, loadingSessionId = null, canRetry = false) }
                showProcessingError()
            } finally {
                sendMutex.unlock()
            }
        }
    }

    private fun showProcessingError() {
        _uiState.update { it.copy(errorMessage = appContext.getString(R.string.analysis_processing_error)) }
    }

    fun dismissError() {
        _uiState.update { it.copy(errorMessage = null) }
    }

    private fun showRewardAdDialog(message: String, requiredCredits: Int) {
        _uiState.update {
            it.copy(
                showRewardAdDialog = true,
                pendingMessage = message,
                pendingCreditCost = requiredCredits
            )
        }
    }

    private suspend fun refundChargedCredits(amount: Int, sessionId: Long?) {
        if (amount <= 0) return
        rewardAdManager.refundChatCredits(amount, sessionId)
    }

    /**
     * sendMessage 내부 처리 로직 (Mutex 내부에서 실행)
     */
    private suspend fun processSendMessage(
        message: String,
        refundGuard: CreditRefundGuard,
        target: Long?,
        localRoute: LocalChatQueryRoute?,
        generation: Long
    ) {
        suspend fun refundOnce(sessionId: Long?) {
            refundGuard.refundOnce(sessionId) { amount, refundSessionId ->
                refundChargedCredits(amount, refundSessionId)
            }
        }

        // 현재 세션 ID 확인, 없으면 새 세션 생성
        var sessionId = target
        if (sessionId == null) {
            sessionId = withContext(Dispatchers.IO) {
                val newSession = ChatSessionEntity(
                    title = message.take(30) + if (message.length > 30) "..." else "",
                    createdAt = System.currentTimeMillis(),
                    updatedAt = System.currentTimeMillis()
                )
                chatDao.insertSession(newSession)
            }
            _uiState.update {
                if (it.isInChatRoom && it.roomGeneration == generation && it.currentSessionId == null) {
                    it.copy(currentSessionId = sessionId)
                } else it
            }
        } else {
            // 첫 메시지면 세션 제목 업데이트
            withContext(Dispatchers.IO) {
                val messageCount = chatDao.getMessageCountBySession(sessionId)
                if (messageCount == 0) {
                    val title = message.take(30) + if (message.length > 30) "..." else ""
                    chatDao.updateSessionTitle(sessionId, title)
                }
            }
        }

        val room = _uiState.value
        if (!room.isInChatRoom || room.roomGeneration != generation || room.currentSessionId != sessionId) {
            withContext(NonCancellable) { refundOnce(sessionId) }
            return
        }
        _uiState.update { it.copy(isLoading = true, loadingSessionId = sessionId) }

        try {
            // ===== Rolling Summary + Windowed Context 전략 적용 =====
            // 모든 DB/API 작업을 IO 스레드에서 실행
            withContext(Dispatchers.IO) {
                if (localRoute != null) {
                    processLocalSimpleLookup(sessionId, message, localRoute)
                    return@withContext
                }

                // 1단계: 메시지 저장 + 요약 갱신 + 컨텍스트 구성
                val chatContext = chatRepository.sendMessageAndBuildContext(
                    sessionId = sessionId,
                    userMessage = message
                )

                // 2단계: 대화 맥락을 포함하여 쿼리 분석 요청
                val contextualMessage =
                    ChatContextBuilder.buildQueryAnalysisContext(appContext, chatContext)
                val analyzeResult = geminiRepository.analyzeQueryNeeds(contextualMessage)
                analyzeResult.exceptionOrNull()?.let { error ->
                    // 인증 실패는 기본 조회로 보완해도 다음 AI 요청에서 해결되지 않는다.
                    if (FirebaseAiRateLimitPolicy.isAppCheckFailure(error)) throw error
                }

                val queryResults = mutableListOf<QueryResult>()

                // clarification 응답 처리 플래그
                var isClarification = false

                analyzeResult.onSuccess { queryRequest ->
                    if (queryRequest != null && queryRequest.isClarification) {
                        refundOnce(sessionId)
                        // Clarification 응답: 추가 확인 질문을 AI 응답으로 표시
                        isClarification = true
                        chatRepository.saveAiResponseAndUpdateSummary(
                            sessionId,
                            queryRequest.clarification ?: ""
                        )
                    } else if (queryRequest != null) {
                        // 3단계: 요청된 쿼리 실행
                        if (queryRequest.queries.isNotEmpty()) {
                            val scopedQueries = ChatIncomeContextPolicy.filterQueries(
                                userMessage = message,
                                queries = queryRequest.queries
                            )
                            for (query in scopedQueries) {
                                val result = queryExecutor.execute(query)
                                if (result != null) {
                                    queryResults.add(result)
                                }
                            }
                        }

                        // AI는 변경 대상을 제안할 수만 있다. 미리보기만으로는 크레딧을 쓰지 않는다.
                        if (queryRequest.actions.isNotEmpty()) {
                            refundOnce(sessionId)
                            val plan = actionExecutor.preview(queryRequest.actions)
                            if (plan == null || !uiState.value.isInChatRoom || uiState.value.currentSessionId != sessionId ||
                                uiState.value.roomGeneration != generation) {
                                chatRepository.saveAiResponseAndUpdateSummary(
                                    sessionId, appContext.getString(R.string.analysis_chat_action_unsupported)
                                )
                            } else {
                                _uiState.update {
                                    if (it.isInChatRoom && it.currentSessionId == sessionId && it.roomGeneration == generation) {
                                        it.copy(changePlan = plan)
                                    } else it
                                }
                            }
                            return@withContext
                        }

                        // 쿼리/액션 모두 없으면 일반 대화로 처리한다.
                        if (queryRequest.queries.isEmpty() && queryRequest.actions.isEmpty()) {
                            MoneyTalkLogger.d("채팅 쿼리 없음: 기본 지출 데이터 전송 생략")
                        }
                    } else {
                        if (shouldUseDefaultQueryResults(message)) {
                            val fallbackResults = queryExecutor.getDefaultResults()
                            queryResults.addAll(fallbackResults)
                        }
                    }
                }.onFailure {
                    if (shouldUseDefaultQueryResults(message)) {
                        val fallbackResults = queryExecutor.getDefaultResults()
                        queryResults.addAll(fallbackResults)
                    }
                }

                // Clarification이면 쿼리/답변 생성을 건너뜀 (사용자의 추가 입력을 기다림)
                if (!isClarification) {
                    // 5단계: 대화 맥락 + 쿼리 결과로 최종 답변 생성
                    val hasFinancialContext =
                        queryResults.isNotEmpty()
                    val monthlyIncome = if (
                        hasFinancialContext &&
                        ChatIncomeContextPolicy.requiresIncomeContext(message)
                    ) {
                        settingsDataStore.getMonthlyIncome()
                    } else {
                        null
                    }

                    val dataContext = queryResults.joinToString("\n\n") { result ->
                        "[${result.queryType.name}]\n${result.data}"
                    }
                    val finalPrompt = ChatContextBuilder.buildFinalAnswerPrompt(
                        context = appContext,
                        chatContext = chatContext,
                        queryResults = dataContext,
                        monthlyIncome = monthlyIncome,
                        actionResults = ""
                    )

                    val finalResult =
                        geminiRepository.generateFinalAnswerWithContext(finalPrompt)

                    finalResult.onSuccess { response ->
                        // AI 응답 저장
                        chatRepository.saveAiResponseAndUpdateSummary(
                            sessionId,
                            response
                        )
                    }.onFailure { e ->
                        refundOnce(sessionId)
                        chatRepository.saveAiResponseAndUpdateSummary(
                            sessionId,
                            if (FirebaseAiRateLimitPolicy.isAppCheckFailure(e)) {
                                appContext.getString(R.string.chat_app_verification_failed)
                            } else {
                                appContext.getString(R.string.error_response, e.message)
                            }
                        )
                        _uiState.update { it.copy(canRetry = it.currentSessionId == sessionId) }
                    }
                }
            }

            _uiState.update { it.copy(isLoading = false, loadingSessionId = null) }
        } catch (e: CancellationException) {
            withContext(NonCancellable) {
                refundOnce(sessionId)
            }
            throw e
        } catch (e: Exception) {
            refundOnce(sessionId)
            withContext(Dispatchers.IO) {
                chatRepository.saveAiResponseAndUpdateSummary(
                    sessionId,
                    if (FirebaseAiRateLimitPolicy.isAppCheckFailure(e)) {
                        appContext.getString(R.string.chat_app_verification_failed)
                    } else {
                        appContext.getString(R.string.error_general, e.message)
                    }
                )
            }
            _uiState.update {
                it.copy(
                    isLoading = false,
                    loadingSessionId = null,
                    canRetry = it.currentSessionId == sessionId
                )
            }
        }
    }

    private suspend fun processLocalSimpleLookup(sessionId: Long, message: String, route: LocalChatQueryRoute) {
        val response = try {
            when {
                route.type == LocalChatQueryType.CLARIFY_SCOPE -> appContext.getString(R.string.analysis_local_scope)
                route.refundScope != null -> appContext.getString(
                    R.string.lookup_local_guide, queryExecutor.refundSummary(route.refundScope)
                )
                else -> {
                    val results = route.queries.mapNotNull { queryExecutor.execute(it) }
                    if (results.size == route.queries.size && results.isNotEmpty()) buildLocalLookupResponse(results)
                    else appContext.getString(R.string.analysis_local_error)
                }
            }
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            appContext.getString(R.string.analysis_local_error)
        }
        chatRepository.saveLocalExchange(sessionId, message, response)
    }

    private fun buildLocalLookupResponse(queryResults: List<QueryResult>): String {
        val resultText = queryResults.joinToString("\n\n") { result -> result.data }
        return appContext.getString(R.string.lookup_local_guide, resultText)
    }

    /**
     * 쿼리 분석이 실패했을 때만 사용하는 보수적 폴백 판정.
     * 일반 인사/잡담에는 최근 지출 내역을 자동 첨부하지 않는다.
     */
    private fun shouldUseDefaultQueryResults(message: String): Boolean {
        val lower = message.lowercase(Locale.KOREA)
        val financialKeywords = listOf(
            "지출", "소비", "결제", "수입", "입금", "돈", "금액", "얼마",
            "가계부", "내역", "카테고리", "분류", "예산", "절약", "분석",
            "비율", "카드", "가게", "상점", "식비", "배달", "카페", "쇼핑",
            "미분류", "중복", "삭제", "수정", "추가", "메모",
            "expense", "spend", "spent", "income", "payment", "budget",
            "category", "categorize", "saving", "analysis", "ratio",
            "card", "store", "transaction", "uncategorized", "duplicate"
        )
        return financialKeywords.any { lower.contains(it) }
    }

    fun resolveChanges(selected: Set<Int>) {
        val state = _uiState.value
        val plan = state.changePlan ?: return
        val sessionId = state.currentSessionId ?: return
        if (state.applyingChanges) return
        _uiState.update { it.copy(applyingChanges = true) }
        viewModelScope.launch {
            try {
                val result = withContext(Dispatchers.IO) {
                    when {
                        selected.isEmpty() -> appContext.getString(R.string.analysis_chat_action_cancelled)
                        actionExecutor.applyConfirmed(plan, selected) ->
                            appContext.getString(R.string.analysis_chat_action_done, selected.size)
                        else -> appContext.getString(R.string.analysis_chat_action_stale)
                    }
                }
                withContext(Dispatchers.IO) {
                    chatRepository.saveAiResponseAndUpdateSummary(sessionId, result)
                }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                _uiState.update { it.copy(errorMessage = appContext.getString(R.string.analysis_change_error)) }
            } finally {
                _uiState.update { it.copy(changePlan = null, applyingChanges = false) }
            }
        }
    }

    fun clearCurrentSessionHistory() {
        viewModelScope.launch {
            _uiState.value.currentSessionId?.let { sessionId ->
                withContext(Dispatchers.IO) {
                    chatDao.deleteChatsBySession(sessionId)
                    chatRepository.clearSessionSummary(sessionId)
                    // 세션 제목 초기화
                    chatDao.updateSessionTitle(sessionId, appContext.getString(R.string.analysis_new_chat))
                }
            }
        }
    }

    fun clearAllHistory() {
        viewModelScope.launch(Dispatchers.IO) {
            chatDao.deleteAll()
        }
    }

    /** 재시도 전에 기존 질문이나 과거 정상 답변을 지우지 않는다. */
    fun retryLastMessage() {
        val message = lastUserMessage ?: return
        if (_uiState.value.canRetry) sendMessage(message)
    }

    // ===== 화면별 온보딩 =====

    fun hasSeenScreenOnboardingFlow(screenId: String) =
        settingsDataStore.hasSeenScreenOnboardingFlow(screenId)

    fun markScreenOnboardingSeen(screenId: String) {
        viewModelScope.launch {
            settingsDataStore.setScreenOnboardingSeen(screenId)
        }
    }
}

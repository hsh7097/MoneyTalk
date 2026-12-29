package com.sanha.moneytalk.core.sms

import com.sanha.moneytalk.core.model.SmsAnalysisResult
import java.util.concurrent.TimeUnit

/**
 * ===== SMS 통합 파이프라인 데이터 모델 =====
 *
 * 파이프라인 전체에서 사용하는 데이터 클래스.
 * SmsInput.body (원본 SMS)가 모든 단계에서 유지됨.
 *
 * 데이터 흐름:
 * SmsInput → (임베딩) → EmbeddedSms → (매칭/파싱) → SmsParseResult
 */

/**
 * 파이프라인 입력 단위
 *
 * 호출자가 SMS를 읽어서 이 형태로 변환하여 SmsPipeline.process()에 전달.
 * body가 원본이며 파이프라인 끝까지 보존됨.
 */
data class SmsInput @JvmOverloads constructor(
    /** 발신번호, 기준시각 및 본문으로 만든 고유 키 */
    val id: String,
    /** ★ 원본 SMS 본문 (파싱/LLM 전달에 사용) */
    val body: String,
    /** 발신번호 (그룹핑 시 1차 분류 키) */
    val address: String,
    /** 실시간 수신과 일치하는 SMS 기준시각 (ms) */
    val date: Long,
    /** 수신함에 기록된 시각. 기존 수신시각 기준 키도 조회해 업데이트 후 재삽입을 막는다. */
    val providerReceivedAt: Long? = null,
    /** 같은 RCS 원문에서 이전 버전이 선택한 본문의 키. 기존 거래와 삭제 이력 조회에만 쓴다. */
    val previousRcsId: String? = null
) {
    val previousId: String?
        get() = previousRcsId ?: providerReceivedAt?.let { key(address, body, it) }

    companion object {
        fun key(address: String, body: String, time: Long): String =
            "${SmsFilter.normalizeAddress(address)}_${time}_${body.hashCode()}"

        fun fromInbox(address: String, body: String, receivedAt: Long, sentAt: Long): SmsInput {
            // 같은 SMS의 DATE_SENT와 수신함 저장 시각은 기기 부하·통신 지연으로 수분 이상 벌어질 수 있다.
            // 서로 다른 메시지의 본문 유사도/중복 허용 시간과 분리하고, 잘못된 단위·미래 시각을 거른다.
            val time = sentAt.takeIf {
                it > 0 && receivedAt - it in -TimeUnit.MINUTES.toMillis(1)..TimeUnit.DAYS.toMillis(7)
            } ?: receivedAt
            return SmsInput(key(address, body, time), body, address, time, receivedAt.takeIf { it != time })
        }
    }
}

/**
 * 임베딩 완료된 SMS
 *
 * SmsPipeline.batchEmbed()의 출력.
 * 원본(input)에 템플릿 + 벡터가 추가된 형태.
 *
 * - input.body: 원본 (파싱/LLM에 사용)
 * - template: 금액/날짜/가게명을 플레이스홀더로 치환한 텍스트 (임베딩 생성용)
 *   예: "[KB]{DATE} {TIME} {STORE} 체크카드출금 {AMOUNT} 잔액{AMOUNT}"
 * - embedding: template로부터 생성된 768차원 벡터 (유사도 비교 + 그룹핑)
 */
data class EmbeddedSms(
    /** ★ 원본 포함 (input.body로 접근) */
    val input: SmsInput,
    /** 템플릿화된 텍스트 (SmsTemplateEngine.templateize 결과) */
    val template: String,
    /** 768차원 임베딩 벡터 (SmsEmbeddingService.generateEmbeddings 결과) */
    val embedding: List<Float>
)

/**
 * 파이프라인 최종 출력
 *
 * 결제로 확인되고 파싱이 성공한 SMS.
 * 호출자는 이것을 ExpenseEntity로 변환하여 DB에 저장.
 */
data class SmsParseResult(
    /** 원본 SMS */
    val input: SmsInput,
    /** 파싱 결과 (금액, 가게명, 카드명, 카테고리, 날짜) */
    val analysis: SmsAnalysisResult,
    /** 판정 tier: 2=벡터매칭(기존 패턴), 3=LLM(새 패턴 생성) */
    val tier: Int,
    /** 유사도 점수 (tier2) 또는 1.0 (tier3) */
    val confidence: Float
)

// ===== SmsSyncCoordinator 관련 모델 =====

/**
 * SMS 유형 분류 결과
 *
 * SmsIncomeFilter.classify()의 반환 타입.
 * SmsPreFilter에서 걸러진 명백한 비결제 SMS와는 다르게,
 * 금융 SMS 중에서 결제 vs 수입을 판별한 결과.
 */
enum class SmsType {
    /** 카드 결제 (지출) — SmsPipeline으로 전달 */
    PAYMENT,
    /** 입금/수입 — 호출자가 IncomeEntity로 변환 */
    INCOME,
    /** 금융 기관 SMS가 아님 (카드 키워드 없음 등) — 무시 */
    SKIP
}

/**
 * SmsSyncCoordinator 처리 결과
 *
 * 호출자(ViewModel)는 이 결과를 받아서:
 * - expenses → ExpenseEntity 변환 → DB 저장
 * - incomes → 수입 파싱 → IncomeEntity → DB 저장
 *   (수입 파싱은 호출자 책임 — sms는 core/sms의 SmsParser를 참조하지 않음)
 */
data class SyncResult(
    /** 결제로 확인되고 파싱 성공한 지출 SMS */
    val expenses: List<SmsParseResult>,
    /** 수입으로 분류된 원본 SMS (파싱 전) */
    val incomes: List<SmsInput>,
    /** 처리 통계 (로깅/UI용) */
    val stats: SyncStats = SyncStats(),
    /** 저장에서 제외한 문자 중 거래처와 금액을 확인한 개별 안내. SMS ID로 대조한다. */
    val notices: Map<String, SmsTransactionNotice> = emptyMap()
)

/**
 * 동기화 처리 통계
 */
data class SyncStats(
    val totalInput: Int = 0,
    val paymentCandidates: Int = 0,
    val incomeCandidates: Int = 0,
    val skipped: Int = 0,
    /** Step 1.5 sender regex Fast Path 매칭 건수 */
    val fastPathMatchCount: Int = 0,
    /** Step 1.5에서 Fast Path 미매칭되어 파이프라인으로 전달된 건수 */
    val fallbackToPipelineCount: Int = 0,
    /** Step 2 파이프라인 벡터 매칭 건수 */
    val pipelineVectorMatchCount: Int = 0,
    /** Step 4에서 벡터 매칭 성공 건수 (기존 패턴 재사용) */
    val vectorMatchCount: Int = 0,
    /** Step 4.5/5에서 LLM으로 최종 파싱된 SMS 건수 */
    val llmProcessCount: Int = 0,
    /** Step 5에서 새로 등록했거나 학습 큐에 적재한 결제 패턴 수 */
    val newPatternsCreated: Int = 0,
    /** Step 4.5에서 regex 실패→LLM 복구된 건수 (기존 패턴, 신규 패턴 아님) */
    val regexFailedRecoveredCount: Int = 0,
    /** Step 2 파이프라인 처리 중 최종 파싱 누락 건수 */
    val pipelineDroppedCount: Int = 0
)

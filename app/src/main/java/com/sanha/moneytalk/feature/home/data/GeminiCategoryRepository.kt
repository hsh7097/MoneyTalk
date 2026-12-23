package com.sanha.moneytalk.feature.home.data

/**
 * 빌드 유형에 따라 선택하는 원격 분류 인터페이스. 기존 이름은 호출부 호환을 위해 유지한다.
 *
 * @see GeminiCategoryRepositoryImpl
 */
interface GeminiCategoryRepository {
    val mappingSource: String get() = "gemini"

    /** Firebase AI Logic 서비스 사용 가능 여부 확인. 메서드명은 기존 호출부 호환을 위해 유지한다. */
    suspend fun hasApiKey(): Boolean

    /** 운영 설정과 일시적인 App Check 차단을 모두 반영한 원격 분류 시도 가능 여부. */
    suspend fun canAttemptClassification(): Boolean

    /**
     * 가게명 목록을 카테고리로 분류
     * Rate Limit (429) 에러 발생 시 지수 백오프로 재시도
     *
     * @param storeNames 분류할 가게명 목록
     * @return Map<가게명, 카테고리>
     */
    suspend fun classifyStoreNames(storeNames: List<String>): Map<String, String>

    /**
     * 단일 가게명 분류
     */
    suspend fun classifySingleStore(storeName: String): String?

    /** 실시간 지출은 현재 상호와 기본 업종만 전송한다. 요청 직전에도 원장 상태를 확인한다. */
    suspend fun classifyReceiptStore(storeName: String, approved: suspend () -> Boolean): String? =
        if (approved()) classifySingleStore(storeName) else null

    /**
     * 수입 출처 목록을 수입 카테고리로 분류
     *
     * @param incomeDescriptions Map<묶음 ID, 출처와 분류에 필요한 설명>
     * @return Map<묶음 ID, 수입카테고리>
     */
    suspend fun classifyIncomeSources(incomeDescriptions: Map<String, String>): Map<String, String>
}

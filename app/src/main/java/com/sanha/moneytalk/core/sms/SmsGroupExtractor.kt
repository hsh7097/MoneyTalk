package com.sanha.moneytalk.core.sms

import com.sanha.moneytalk.core.sms.GeminiSmsExtractor.LlmExtractionResult
import com.sanha.moneytalk.core.sms.GeminiSmsExtractor.LlmRegexResult
import com.sanha.moneytalk.core.sms.GeminiSmsExtractor.MainRegexContext

/** 그룹 분류에서 외부 요청과 로컬 규칙 검증을 분리한다. */
interface SmsGroupExtractor {
    suspend fun extractFromSmsWithReference(
        smsBody: String,
        smsTimestamp: Long = 0L,
        referenceContext: String = ""
    ): LlmExtractionResult?

    suspend fun generateRegexForGroup(
        smsBodies: List<String>,
        smsTimestamps: List<Long> = emptyList(),
        mainRegexContext: MainRegexContext? = null
    ): LlmRegexResult?

    suspend fun repairRegexFromClassifier(
        currentRegex: LlmRegexResult,
        allSamples: List<String>,
        failedSampleBodies: List<String>,
        failedSampleDiagnostics: List<String>,
        passRatio: Float
    ): LlmRegexResult?

    suspend fun extractFromSmsBatch(
        smsMessages: List<String>,
        smsTimestamps: List<Long> = emptyList()
    ): List<LlmExtractionResult?>

    suspend fun extractFromSmsBatchWithReference(
        smsMessages: List<String>,
        smsTimestamps: List<Long> = emptyList(),
        referenceContext: String = ""
    ): List<LlmExtractionResult?>
}

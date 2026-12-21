package com.sanha.moneytalk.core.sms

import com.sanha.moneytalk.core.sms.GeminiSmsExtractor.LlmExtractionResult
import com.sanha.moneytalk.core.sms.GeminiSmsExtractor.LlmRegexResult
import com.sanha.moneytalk.core.sms.GeminiSmsExtractor.MainRegexContext

internal class StubExtractor(
    private val amount: Int = 3_500,
    private val batchAmount: Int = amount,
    private val generated: LlmRegexResult? = null,
    private val unavailable: Boolean = false
) : SmsGroupExtractor {
    var representativeCalls = 0
    var regexCalls = 0
    var batchCalls = 0

    override suspend fun extractFromSmsWithReference(
        smsBody: String, smsTimestamp: Long, referenceContext: String
    ): LlmExtractionResult? {
        representativeCalls++
        if (unavailable) return null
        return LlmExtractionResult(true, amount, "테스트상점", "신한")
    }

    override suspend fun generateRegexForGroup(
        smsBodies: List<String>, smsTimestamps: List<Long>, mainRegexContext: MainRegexContext?
    ): LlmRegexResult? {
        regexCalls++
        return generated
    }

    override suspend fun repairRegexFromClassifier(
        currentRegex: LlmRegexResult, allSamples: List<String>, failedSampleBodies: List<String>,
        failedSampleDiagnostics: List<String>, passRatio: Float
    ): LlmRegexResult? = null

    override suspend fun extractFromSmsBatch(
        smsMessages: List<String>, smsTimestamps: List<Long>
    ): List<LlmExtractionResult?> {
        batchCalls++
        if (unavailable) return List(smsMessages.size) { null }
        return smsMessages.map { LlmExtractionResult(true, batchAmount, "테스트상점", "신한") }
    }

    override suspend fun extractFromSmsBatchWithReference(
        smsMessages: List<String>, smsTimestamps: List<Long>, referenceContext: String
    ) = extractFromSmsBatch(smsMessages, smsTimestamps)
}

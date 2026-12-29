package com.sanha.moneytalk.core.sms

import com.google.firebase.database.FirebaseDatabase
import com.google.firebase.database.ServerValue
import com.sanha.moneytalk.BuildConfig
import com.sanha.moneytalk.core.util.MoneyTalkLogger
import javax.inject.Inject
import javax.inject.Singleton

/** 진단 경로와 값은 고정된 분류와 1회 증가만 허용한다. 메시지와 거래 정보는 인자로 받지 않는다. */
@Singleton
class SmsRuleCounters internal constructor(
    private val disabled: Boolean,
    private val write: (String, Long) -> Unit
) {
    @Inject
    constructor(database: FirebaseDatabase?) : this(BuildConfig.DEBUG || database == null, { path, delta ->
        database?.getReference(path)?.setValue(ServerValue.increment(delta))
            ?.addOnFailureListener { MoneyTalkLogger.w("문자 처리 건수 갱신 실패") }
    })

    enum class Bank {
        KAKAO, KB_BANK, KB_CARD, OTHER;

        companion object {
            fun fromSender(address: String): Bank = when (SmsFilter.bankSender(address)) {
                "15993333" -> KAKAO
                "16449999", "15889999", "15999999" -> KB_BANK
                "15881688" -> KB_CARD
                else -> OTHER
            }
        }
    }

    enum class Event { NO_RULE, LOCAL_MISS, LEARNED_SINGLE, LEARNED_GROUP }

    internal fun path(bank: Bank, event: Event) =
        "sms_origin/aggregate_v3/${bank.name.lowercase()}/${event.name.lowercase()}"

    fun increment(bank: Bank, event: Event) {
        increment(path(bank, event))
    }

    internal fun incrementFailure(bank: Bank, failure: SmsRuleFailure, shape: SmsRuleShape?) {
        val event = if (failure == SmsRuleFailure.NO_RULE) Event.NO_RULE else Event.LOCAL_MISS
        // 기존 숫자 노드와 새 세부 누계를 분리해 한쪽이 거절돼도 다른 쓰기에 영향을 주지 않는다.
        increment(bank, event)
        if (shape == null) return
        increment(
            "sms_origin/failure_v1/${bank.name.lowercase()}/${event.name.lowercase()}/" +
                "${failure.stage}/${failure.reason}/${shape.name.lowercase()}"
        )
    }

    private fun increment(path: String) {
        if (disabled) return
        try {
            write(path, 1L)
        } catch (e: Exception) {
            MoneyTalkLogger.w("문자 처리 건수 갱신 실패: ${e.javaClass.simpleName}")
        }
    }
}

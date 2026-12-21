package com.sanha.moneytalk.core.sms

import com.google.firebase.database.FirebaseDatabase
import com.google.firebase.database.ServerValue
import com.sanha.moneytalk.BuildConfig
import com.sanha.moneytalk.core.util.MoneyTalkLogger
import javax.inject.Inject
import javax.inject.Singleton

/** 진단 경로와 값은 고정된 분류와 1회 증가만 허용한다. 메시지와 거래 정보는 인자로 받지 않는다. */
@Singleton
class SmsRuleCounters @Inject constructor(private val database: FirebaseDatabase?) {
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
        if (BuildConfig.DEBUG || database == null) return
        try {
            database.getReference(path(bank, event)).setValue(ServerValue.increment(1L))
                .addOnFailureListener { MoneyTalkLogger.w("문자 처리 건수 갱신 실패") }
        } catch (e: Exception) {
            MoneyTalkLogger.w("문자 처리 건수 갱신 실패: ${e.javaClass.simpleName}")
        }
    }
}

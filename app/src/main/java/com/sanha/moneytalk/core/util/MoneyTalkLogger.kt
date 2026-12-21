package com.sanha.moneytalk.core.util

import android.util.Log
import com.sanha.moneytalk.BuildConfig

/**
 * 앱 전역 공용 로거.
 *
 * - 태그를 MoneyTalkLog로 통일
 * - d/i 문자열은 디버그 빌드에서만 출력. 개인용 검증 집계는 정수 인자만 허용
 * - w/e 레벨은 릴리즈에서도 출력
 */
object MoneyTalkLogger {

    private const val TAG = "MoneyTalkLog"

    fun d(message: String) {
        if (!BuildConfig.DEBUG) return
        Log.d(TAG, message)
    }

    fun i(message: String) {
        if (!BuildConfig.DEBUG) return
        Log.i(TAG, message)
    }

    internal fun storeIndexCounts(eligible: Int, pending: Int, remaining: Int) {
        if (BuildConfig.BUILD_TYPE != "personal") return
        Log.i(TAG, "[StoreIndex] eligible=$eligible pending=$pending remaining=$remaining")
    }

    internal fun classificationCounts(expensePending: Int, incomePending: Int) {
        if (BuildConfig.BUILD_TYPE != "personal") return
        Log.i(TAG, "[Pending] expenses=$expensePending incomes=$incomePending")
    }

    internal fun heldIncomes(noContext: Int, tooLong: Int, filtered: Int) {
        if (BuildConfig.BUILD_TYPE != "personal" || noContext + tooLong + filtered == 0) return
        Log.i(TAG, "[HeldIncomes] noContext=$noContext tooLong=$tooLong filtered=$filtered")
    }

    internal fun lunaWrites(expenses: Int, incomes: Int) {
        if (BuildConfig.BUILD_TYPE != "personal") return
        Log.i(TAG, "[LunaWrites] expenses=$expenses incomes=$incomes")
    }

    fun w(message: String) {
        Log.w(TAG, message)
    }

    fun w(message: String, throwable: Throwable) {
        Log.w(TAG, message, throwable)
    }

    fun e(message: String) {
        Log.e(TAG, message)
    }

    fun e(message: String, throwable: Throwable) {
        Log.e(TAG, message, throwable)
    }
}

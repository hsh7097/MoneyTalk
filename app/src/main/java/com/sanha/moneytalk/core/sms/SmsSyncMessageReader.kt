package com.sanha.moneytalk.core.sms

import android.content.Context
import com.sanha.moneytalk.R
import com.sanha.moneytalk.core.util.MoneyTalkLogger
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

private class SmsPrimaryProviderReadException(message: String) : Exception(message)

/**
 * 동기화 대상 기간의 SMS/MMS/RCS 원본을 읽는 책임만 가진다.
 */
@Singleton
class SmsSyncMessageReader @Inject constructor(
    private val smsReaderV2: SmsReaderV2,
    @ApplicationContext private val context: Context
) {

    suspend fun read(
        range: Pair<Long, Long>,
        rcsRange: Pair<Long, Long> = range,
        requireCompleteInbox: Boolean = true
    ): SmsReaderV2.SmsReadResult {
        val readResult = smsReaderV2.readAllMessagesByDateRange(
            context.contentResolver,
            range.first,
            range.second,
            rcsStartDate = rcsRange.first,
            rcsEndDate = rcsRange.second
        )
        if (!readResult.canProcess(requireCompleteInbox)) {
            throw SmsPrimaryProviderReadException(context.getString(R.string.sync_sms_read_failed))
        }

        MoneyTalkLogger.i("syncSmsV2 SMS 읽기: ${readResult.messages.size}건")
        return readResult
    }
}

/** 월별 조회는 부분 성공을 완료로 기록하거나 크레딧을 확정하기 전에 중단한다. */
internal fun SmsReaderV2.SmsReadResult.canProcess(requireCompleteInbox: Boolean): Boolean =
    smsProviderReadSucceeded && (!requireCompleteInbox || mmsProviderReadSucceeded)

/** SMS와 MMS의 조회 시각은 공유한다. RCS는 해당 채널의 성공 시각만 갱신한다. */
internal suspend fun SmsReaderV2.SmsReadResult.saveSuccessfulScans(
    endTime: Long,
    saveInboxTime: suspend (Long) -> Unit,
    saveRcsTime: suspend (Long) -> Unit
) {
    if (inboxReadSucceeded) saveInboxTime(endTime)
    if (rcsProviderReadSucceeded) saveRcsTime(endTime)
}

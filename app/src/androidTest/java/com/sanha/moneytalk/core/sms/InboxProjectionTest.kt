package com.sanha.moneytalk.core.sms

import android.database.MatrixCursor
import android.database.sqlite.SQLiteException
import android.provider.Telephony
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class InboxProjectionTest {
    @Test
    fun supportedProviderUsesSentTimeOnTheFirstRead() {
        var attempts = 0
        val cursor = SmsReaderV2.queryInbox { columns ->
            attempts++
            MatrixCursor(columns)
        }
        requireNotNull(cursor).use {
            assertTrue(it.getColumnIndex(Telephony.Sms.DATE_SENT) >= 0)
            assertTrue(it.getColumnIndex(Telephony.Sms.DATE) >= 0)
        }
        assertEquals(1, attempts)
    }

    @Test
    fun unsupportedProviderGetsOneRetryWithoutSentTime() {
        for (failure in listOf(null, IllegalArgumentException(), SQLiteException(), UnsupportedOperationException())) {
            var attempts = 0
            val cursor = SmsReaderV2.queryInbox { columns ->
                attempts++
                if (Telephony.Sms.DATE_SENT in columns) {
                    if (failure != null) throw failure
                    null
                } else MatrixCursor(columns)
            }
            requireNotNull(cursor).use {
                assertEquals(-1, it.getColumnIndex(Telephony.Sms.DATE_SENT))
                assertTrue(it.getColumnIndex(Telephony.Sms.DATE) >= 0)
                assertTrue(it.getColumnIndex(Telephony.Sms.BODY) >= 0)
            }
            assertEquals(2, attempts)
        }
    }

    @Test
    fun permissionDenialIsNotRetriedAsAnUnsupportedColumn() {
        var attempts = 0
        val result = runCatching {
            SmsReaderV2.queryInbox {
                attempts++
                throw SecurityException()
            }
        }
        assertTrue(result.exceptionOrNull() is SecurityException)
        assertEquals(1, attempts)
    }
}

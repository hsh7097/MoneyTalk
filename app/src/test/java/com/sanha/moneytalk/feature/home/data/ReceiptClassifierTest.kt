package com.sanha.moneytalk.feature.home.data

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ReceiptClassifierTest {
    @Test fun oneRemoteCheckEvenWhenTheSenderValidatesTwice() = runBlocking {
        var fetches = 0
        var localChecks = 0
        var ledgerChecks = 0
        var sends = 0
        val classifier = prepareReceipt({ fetches++; true }, { localChecks++; true }) { name, approved ->
            assertEquals("LUNA PIZZERIA", name)
            if (!approved() || !approved()) return@prepareReceipt null
            sends++
            "식비"
        }
        assertEquals("식비", requireNotNull(classifier).classify("LUNA PIZZERIA") { ledgerChecks++; true })
        assertEquals(1, fetches)
        assertEquals(2, localChecks)
        assertEquals(2, ledgerChecks)
        assertEquals(1, sends)
    }

    @Test fun unavailableIsRetryableAndNeverReachesTheSender() = runBlocking {
        val classifier = prepareReceipt({ false }, { error("no local check") }) { _, _ -> error("no send") }
        assertNull(classifier)
    }

    @Test fun lateServiceDisableOrLedgerEditStopsSending() = runBlocking {
        for (disableService in listOf(false, true)) {
            var allowed = true
            var unchanged = true
            val classifier = prepareReceipt({ true }, { allowed }) { _, approved ->
                check(approved())
                if (disableService) allowed = false else unchanged = false
                if (approved()) error("revoked request")
                null
            }
            assertNull(requireNotNull(classifier).classify("LUNA PIZZERIA") { unchanged })
        }
    }
}

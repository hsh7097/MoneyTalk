package com.sanha.moneytalk.feature.home.data

import android.util.Base64
import androidx.test.platform.app.InstrumentationRegistry
import com.sanha.moneytalk.BuildConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.math.BigInteger
import java.security.KeyFactory
import java.security.MessageDigest
import java.security.Signature
import java.security.interfaces.ECPublicKey
import java.security.spec.X509EncodedKeySpec

class PersonalDeviceSignerInstrumentedTest {
    @Test
    fun lazyPreparationExportsStableFingerprintAndSignsTimestampAndRawBody() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val signer = PersonalDeviceSigner(context)
        val body = "분류\r\n".toByteArray() + byteArrayOf(0, -1)
        val before = System.currentTimeMillis()
        val headers = signer.headers(body)
        val timestamp = headers.getValue("X-MT-Time")
        assertTrue(timestamp.toLong() in before..System.currentTimeMillis())
        assertEquals(setOf("X-MT-Time", "X-MT-Key", "X-MT-Signature"), headers.keys)
        assertFalse(headers.values.any { '\r' in it || '\n' in it })

        val encodedKey = Base64.decode(headers.getValue("X-MT-Key"), Base64.NO_WRAP)
        val key = KeyFactory.getInstance("EC").generatePublic(X509EncodedKeySpec(encodedKey)) as ECPublicKey
        assertEquals(256, key.params.curve.field.fieldSize)
        val digest = MessageDigest.getInstance("SHA-256").digest(encodedKey)
        val expected = BigInteger(1, digest).toString(16).padStart(64, '0')
        val file = File(checkNotNull(context.getExternalFilesDir(null)), "moneytalk-classifier-fingerprint.txt")
        fun assertFingerprintExport() {
            if (BuildConfig.BUILD_TYPE == "personal") {
                assertEquals(expected, file.readText(Charsets.US_ASCII))
            } else {
                assertFalse(file.exists())
            }
        }

        assertFingerprintExport()
        assertEquals(expected, signer.prepare())
        val other = PersonalDeviceSigner(context)
        assertEquals(expected, other.prepare())
        assertEquals(headers.getValue("X-MT-Key"), other.headers(body).getValue("X-MT-Key"))
        assertFingerprintExport()

        val signature = Base64.decode(headers.getValue("X-MT-Signature"), Base64.NO_WRAP)
        fun verifies(time: String, payload: ByteArray): Boolean =
            Signature.getInstance("SHA256withECDSA").run {
                initVerify(key)
                update("$time\n".toByteArray(Charsets.US_ASCII) + payload)
                verify(signature)
            }

        assertTrue(verifies(timestamp, body))
        assertFalse(verifies(timestamp, body + 1.toByte()))
        assertFalse(verifies((timestamp.toLong() + 1).toString(), body))
    }
}

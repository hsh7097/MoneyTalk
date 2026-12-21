package com.sanha.moneytalk.feature.home.data

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import com.sanha.moneytalk.BuildConfig
import java.io.File
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.MessageDigest
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import java.util.Locale

/** 개인 키는 AndroidKeyStore에서만 사용하고, 개인 설치본에 한해서 등록용 지문을 내보낸다. */
internal class PersonalDeviceSigner(private val context: Context) {
    private lateinit var keyPair: KeyPair

    @Synchronized
    fun prepare(): String = synchronized(keyStoreLock) {
        val pair = loadOrCreateKey()
        val fingerprint = MessageDigest.getInstance("SHA-256").digest(pair.public.encoded)
            .joinToString("") { "%02x".format(Locale.ROOT, it.toInt() and 0xff) }
        if (BuildConfig.BUILD_TYPE == "personal") exportFingerprint(fingerprint)
        keyPair = pair
        fingerprint
    }

    private fun exportFingerprint(fingerprint: String) {
        val file = File(checkNotNull(context.getExternalFilesDir(null)), FINGERPRINT_FILE)
        if (!file.isFile || file.length() != fingerprint.length.toLong() ||
            file.readText(Charsets.US_ASCII) != fingerprint
        ) {
            file.writeText(fingerprint, Charsets.US_ASCII)
        }
    }

    @Synchronized
    fun headers(body: ByteArray): Map<String, String> {
        if (!::keyPair.isInitialized) prepare()
        val timestamp = System.currentTimeMillis().toString()
        val signature = Signature.getInstance("SHA256withECDSA").run {
            initSign(keyPair.private)
            update(timestamp.toByteArray(Charsets.US_ASCII))
            update('\n'.code.toByte())
            update(body)
            sign()
        }
        return mapOf(
            "X-MT-Time" to timestamp,
            "X-MT-Key" to Base64.encodeToString(keyPair.public.encoded, Base64.NO_WRAP),
            "X-MT-Signature" to Base64.encodeToString(signature, Base64.NO_WRAP)
        )
    }

    private fun loadOrCreateKey(): KeyPair {
        val store = KeyStore.getInstance(KEY_STORE).apply { load(null) }
        val entry = store.getEntry(KEY_ALIAS, null)
        if (entry != null) {
            check(entry is KeyStore.PrivateKeyEntry)
            return KeyPair(entry.certificate.publicKey, entry.privateKey)
        }

        val generator = KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC, KEY_STORE)
        generator.initialize(
            KeyGenParameterSpec.Builder(KEY_ALIAS, KeyProperties.PURPOSE_SIGN)
                .setAlgorithmParameterSpec(ECGenParameterSpec("secp256r1"))
                .setDigests(KeyProperties.DIGEST_SHA256)
                .build()
        )
        return generator.generateKeyPair()
    }

    private companion object {
        const val KEY_STORE = "AndroidKeyStore"
        const val KEY_ALIAS = "moneytalk.personal.classifier.v1"
        const val FINGERPRINT_FILE = "moneytalk-classifier-fingerprint.txt"
        val keyStoreLock = Any()
    }
}

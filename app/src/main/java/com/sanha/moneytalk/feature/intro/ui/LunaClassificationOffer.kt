package com.sanha.moneytalk.feature.intro.ui

import android.app.AlertDialog
import android.widget.Toast
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.withResumed
import com.sanha.moneytalk.R
import com.sanha.moneytalk.core.firebase.PlayAiConsent
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** 첫 자동 분류 전에 선택한다. 뒤로 가거나 창이 사라져도 OpenAI에 동의하지 않는다. */
internal fun IntroActivity.offerLunaClassification(onDone: () -> Unit) {
    fun choose(granted: Boolean) {
        lifecycleScope.launch {
            val saved = withContext(Dispatchers.IO) {
                PlayAiConsent.setGranted(applicationContext, granted, onlyIfUnset = true)
            }
            if (!saved) Toast.makeText(this@offerLunaClassification, R.string.settings_play_ai_save_failed, Toast.LENGTH_SHORT).show()
            onDone()
        }
    }

    lifecycleScope.launch {
        val dialog = lifecycle.withResumed {
            AlertDialog.Builder(this@offerLunaClassification)
                .setTitle(R.string.intro_luna_title)
                .setMessage(R.string.settings_play_ai_consent_body)
                .setPositiveButton(R.string.intro_luna_agree) { _, _ -> choose(true) }
                .setNegativeButton(R.string.intro_keep_gemini) { _, _ -> choose(false) }
                .setOnCancelListener { onDone() }
                .show()
        }
        try {
            awaitCancellation()
        } finally {
            dialog.dismiss()
        }
    }
}

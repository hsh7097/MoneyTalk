package com.sanha.moneytalk.feature.spendingalert

import android.content.Context
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.annotation.MainThread
import androidx.annotation.RequiresApi
import com.sanha.moneytalk.core.util.MoneyTalkLogger

/** 미확인 결제가 있을 때만 오디오 모드를 관찰한다. 전화번호나 통화 기록은 사용하지 않는다. */
@MainThread
internal class SpendingCallGuard(
    private val context: Context,
    private val onReady: () -> Unit
) {
    private val audio by lazy { context.getSystemService(AudioManager::class.java) }
    private val main = Handler(Looper.getMainLooper())
    private var detach: (() -> Unit)? = null
    private var notified = false
    private var held = false
    private var settling = false
    private val resume = Runnable {
        settling = false
        if (detach != null && held && !busy()) {
            held = false
            onReady()
        }
    }

    fun callNotification(active: Boolean) {
        notified = active
        if (detach != null) refresh()
    }

    fun shouldWait(): Boolean {
        if (detach == null) {
            detach = if (Build.VERSION.SDK_INT >= 31) listen() ?: poll() else poll()
        }
        refresh()
        return held
    }

    fun stop() {
        val remove = detach ?: return
        detach = null
        held = false
        settling = false
        main.removeCallbacks(resume)
        remove()
    }

    private fun busy(): Boolean {
        if (notified) return true
        val mode = audio.mode
        return mode == AudioManager.MODE_RINGTONE || mode == AudioManager.MODE_IN_CALL ||
            mode == AudioManager.MODE_IN_COMMUNICATION ||
            (Build.VERSION.SDK_INT >= 30 && mode == AudioManager.MODE_CALL_SCREENING) ||
            (Build.VERSION.SDK_INT >= 33 && (mode == AudioManager.MODE_CALL_REDIRECT ||
                mode == AudioManager.MODE_COMMUNICATION_REDIRECT))
    }

    private fun refresh() {
        if (busy()) {
            main.removeCallbacks(resume)
            settling = false
            held = true
        } else if (held && !settling) {
            // 수신 화면에서 통화 화면으로 전환될 때 잠깐 일반 모드가 될 수 있다.
            settling = true
            main.postDelayed(resume, 1_500L)
        }
    }

    @RequiresApi(31)
    private fun listen(): (() -> Unit)? {
        val listener = AudioManager.OnModeChangedListener { if (detach != null) refresh() }
        try {
            audio.addOnModeChangedListener(context.mainExecutor, listener)
        } catch (e: RuntimeException) {
            MoneyTalkLogger.w("[SpendingAlert] audio listener unavailable: " + e.javaClass.simpleName)
            return null
        }
        return { audio.removeOnModeChangedListener(listener) }
    }

    private fun poll(): () -> Unit {
        val check = object : Runnable {
            override fun run() {
                if (detach == null) return
                refresh()
                main.postDelayed(this, 350L)
            }
        }
        main.postDelayed(check, 350L)
        return { main.removeCallbacks(check) }
    }
}

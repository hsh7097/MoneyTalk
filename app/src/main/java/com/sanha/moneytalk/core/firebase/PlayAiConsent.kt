package com.sanha.moneytalk.core.firebase

import android.content.Context
import com.sanha.moneytalk.BuildConfig
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow

/** Play의 선택 동의는 설치 단위로만 보관한다. 개인 설치본과 디버그에서는 값을 공유하지 않는다. */
object PlayAiConsent {
    private const val PREFERENCES = "play_ai_consent"
    private const val GRANTED = "classification_and_store_embeddings_v1"
    val isRelease = BuildConfig.BUILD_TYPE == "release"
    private val activations = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    internal val activated = activations.asSharedFlow()

    fun isGranted(context: Context): Boolean =
        isRelease && context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE).getBoolean(GRANTED, false)

    internal fun needsChoice(context: Context): Boolean =
        shouldOfferLuna(BuildConfig.BUILD_TYPE, context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE).contains(GRANTED))

    internal fun shouldOfferLuna(buildType: String, hasChoice: Boolean): Boolean =
        buildType == "release" && !hasChoice

    @Synchronized
    fun setGranted(context: Context, granted: Boolean, onlyIfUnset: Boolean = false): Boolean {
        if (!isRelease) return false
        val settings = context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)
        // 명시적으로 Gemini를 선택한 경우도 저장한다. 이전 버전의 동의·철회 기록은 그대로 쓴다.
        if (settings.contains(GRANTED) && (onlyIfUnset || settings.getBoolean(GRANTED, false) == granted)) return true
        if (!settings.edit().putBoolean(GRANTED, granted).commit()) {
            settings.edit().remove(GRANTED).apply()
            return false
        }
        if (granted) activations.tryEmit(Unit)
        return true
    }

    internal fun useOpenAi(context: Context): Boolean =
        enabledFor(BuildConfig.BUILD_TYPE, isGranted(context))

    internal fun enabledFor(buildType: String, granted: Boolean): Boolean =
        buildType == "personal" || (buildType == "release" && granted)
}

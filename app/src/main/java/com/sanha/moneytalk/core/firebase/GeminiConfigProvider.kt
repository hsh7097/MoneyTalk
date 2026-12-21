package com.sanha.moneytalk.core.firebase

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

/** Provides remotely managed AI service state and model names without exposing API keys. */
@Singleton
class GeminiConfigProvider @Inject constructor(
    private val premiumManager: PremiumManager,
    @ApplicationContext private val context: Context
) {
    suspend fun isServiceAvailable(): Boolean {
        return premiumManager.isAiServiceEnabled()
    }

    /** 문자 처리와 분류는 연결이 없을 때 서버 설정 조회를 기다리지 않는다. */
    suspend fun isAvailableForSync(): Boolean {
        val manager = context.getSystemService(ConnectivityManager::class.java) ?: return false
        val network = manager.activeNetwork ?: return false
        val capabilities = manager.getNetworkCapabilities(network) ?: return false
        return capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) && isServiceAvailable()
    }

    val modelConfig: GeminiModelConfig
        get() = premiumManager.premiumConfig.value.modelConfig

    val modelConfigFlow: Flow<GeminiModelConfig> =
        premiumManager.premiumConfig.map { it.modelConfig }

    val serviceStatusFlow: Flow<ServiceStatus> = premiumManager.serviceStatusFlow
}

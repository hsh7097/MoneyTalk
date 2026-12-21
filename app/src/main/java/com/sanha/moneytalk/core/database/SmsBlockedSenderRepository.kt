package com.sanha.moneytalk.core.database

import com.sanha.moneytalk.core.database.dao.SmsBlockedSenderDao
import com.sanha.moneytalk.core.database.entity.SmsBlockedSenderEntity
import com.sanha.moneytalk.core.sms.SmsFilter
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import javax.inject.Inject
import javax.inject.Singleton

/**
 * SMS 수신거부 발신번호 Repository
 *
 * 발신번호 정규화는 [SmsFilter.normalizeAddress]를 재사용하여
 * 저장 시와 비교 시 동일한 정규화 로직을 보장합니다.
 */
@Singleton
class SmsBlockedSenderRepository @Inject constructor(
    private val dao: SmsBlockedSenderDao
) {

    /** 차단 전 시작된 조회가 늦게 끝나도 비어 있던 목록을 캐시에 되살리지 않는다. */
    private val cacheMutex = Mutex()
    private var cachedBlockedAddresses: Set<String>? = null

    /** 설정 화면 목록 관찰 */
    fun observeBlockedSenders(): Flow<List<SmsBlockedSenderEntity>> = dao.observeAll()

    /** 파싱 필터링용 주소 조회 (백그라운드 스레드에서 호출) */
    suspend fun getBlockedAddressSet(): Set<String> = cacheMutex.withLock {
        cachedBlockedAddresses ?: dao.getAllAddresses()
            .map(SmsFilter::senderKey)
            .filter { it.isNotBlank() }
            .toSet()
            .also { cachedBlockedAddresses = it }
    }

    suspend fun isBlocked(address: String): Boolean = SmsFilter.senderKey(address) in getBlockedAddressSet()

    /** 수신거부 번호 추가 */
    suspend fun addBlockedSender(rawAddress: String): Boolean {
        val trimmed = rawAddress.trim()
        val normalized = SmsFilter.normalizeAddress(trimmed)
        if (normalized.isBlank()) return false

        cacheMutex.withLock {
            dao.insert(
                SmsBlockedSenderEntity(
                    address = normalized,
                    rawAddress = trimmed
                )
            )
            cachedBlockedAddresses = null
        }
        return true
    }

    /** 수신거부 번호 삭제 */
    suspend fun removeBlockedSender(address: String): Boolean {
        val normalized = SmsFilter.normalizeAddress(address)
        if (normalized.isBlank()) return false
        return cacheMutex.withLock {
            val deleted = dao.deleteByAddress(normalized)
            if (deleted > 0) cachedBlockedAddresses = null
            deleted > 0
        }
    }
}

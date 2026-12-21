package com.sanha.moneytalk.core.sms

import com.sanha.moneytalk.core.database.dao.SmsPatternDao
import com.sanha.moneytalk.core.database.entity.SmsPatternEntity
import kotlinx.coroutines.flow.flowOf

internal class InMemorySmsPatternDao : SmsPatternDao {
    private val rows = linkedMapOf<Long, SmsPatternEntity>()
    private var nextId = 1L

    fun getSingle() = rows.values.single()

    override suspend fun insert(pattern: SmsPatternEntity): Long {
        val id = pattern.id.takeIf { it > 0 } ?: nextId++
        rows[id] = pattern.copy(id = id)
        return id
    }
    override suspend fun insertAll(patterns: List<SmsPatternEntity>) = patterns.forEach { insert(it) }
    override suspend fun update(pattern: SmsPatternEntity) { rows[pattern.id] = pattern }
    override suspend fun delete(pattern: SmsPatternEntity) { rows.remove(pattern.id) }
    override suspend fun getAllPaymentPatterns() = rows.values.filter { it.isPayment }
    override suspend fun getAllNonPaymentPatterns() = rows.values.filterNot { it.isPayment }
    override suspend fun getAllPatterns() = rows.values.toList()
    override suspend fun getPatternsBySender(address: String) = rows.values.filter { it.senderAddress == address }
    override suspend fun getMainPatternBySender(address: String) = getMainPatternsBySenders(listOf(address)).firstOrNull()
    override suspend fun getMainPatternsBySenders(addresses: List<String>) =
        rows.values.filter { it.senderAddress in addresses && it.isMainGroup && it.isPayment }
    override suspend fun getPatternCount() = rows.size
    override suspend fun getPaymentPatternCount() = getAllPaymentPatterns().size
    override suspend fun incrementMatchCount(patternId: Long, timestamp: Long) =
        incrementMatchCountBy(patternId, 1, timestamp)
    override suspend fun incrementMatchCountBy(patternId: Long, count: Int, timestamp: Long) {
        val row = rows.getValue(patternId)
        rows[patternId] = row.copy(matchCount = row.matchCount + count, lastMatchedAt = timestamp)
    }
    override suspend fun deleteStalePatterns(threshold: Long) { rows.values.removeAll { it.lastMatchedAt < threshold } }
    override suspend fun deleteAll() = rows.clear()
    override fun observeAllPatterns() = flowOf(rows.values.toList())
}

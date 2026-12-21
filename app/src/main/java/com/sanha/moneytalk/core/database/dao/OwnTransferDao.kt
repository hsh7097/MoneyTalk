package com.sanha.moneytalk.core.database.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.sanha.moneytalk.core.database.entity.TransferPairKey
import kotlinx.coroutines.flow.Flow

@Dao
interface OwnTransferDao {
    @Query("SELECT * FROM dismissed_transfers")
    fun observeDismissed(): Flow<List<TransferPairKey>>

    @Query("SELECT * FROM dismissed_transfers")
    suspend fun dismissed(): List<TransferPairKey>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun dismiss(pair: TransferPairKey): Long

    @Query("DELETE FROM dismissed_transfers WHERE withdrawalKey = :outKey AND depositKey = :inKey")
    suspend fun showAgain(outKey: String, inKey: String): Int

    @Query("UPDATE expenses SET transferPeerSmsId = :peer WHERE smsId = :key")
    suspend fun setDeposit(key: String, peer: String?): Int

    @Query("UPDATE incomes SET transferPeerSmsId = :peer WHERE smsId = :key")
    suspend fun setWithdrawal(key: String, peer: String?): Int
}

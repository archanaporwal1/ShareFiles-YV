package com.example.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface TransferHistoryDao {
    @Query("SELECT * FROM transfer_history ORDER BY timestampMs DESC")
    fun observeAllHistory(): Flow<List<TransferHistoryEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertHistory(item: TransferHistoryEntity): Long

    @Query("DELETE FROM transfer_history WHERE id = :id")
    suspend fun deleteHistoryById(id: Long)

    @Query("DELETE FROM transfer_history")
    suspend fun clearAllHistory()

    @Query("SELECT * FROM trusted_devices ORDER BY addedAtMs DESC")
    fun observeTrustedDevices(): Flow<List<TrustedDeviceEntity>>

    @Query("SELECT EXISTS(SELECT 1 FROM trusted_devices WHERE deviceId = :deviceId OR fingerprintSha256 = :fingerprint)")
    suspend fun isDeviceTrusted(deviceId: String, fingerprint: String): Boolean

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertTrustedDevice(device: TrustedDeviceEntity)

    @Query("DELETE FROM trusted_devices WHERE deviceId = :deviceId")
    suspend fun removeTrustedDevice(deviceId: String)
}

package com.opensourcebhaiya.otpsync.data

import androidx.room.*
import kotlinx.coroutines.flow.Flow

@Dao
interface OtpDao {
    @Query("SELECT * FROM otps ORDER BY receivedAt DESC")
    fun getAllOtps(): Flow<List<OtpEntity>>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertOtp(otp: OtpEntity): Long

    @Query("SELECT * FROM otps ORDER BY receivedAt DESC LIMIT 1")
    fun getLatestOtpFlow(): Flow<OtpEntity?>

    @Query("SELECT * FROM otps ORDER BY receivedAt DESC LIMIT 1")
    fun getLatestOtpSync(): OtpEntity?

    @Query("SELECT * FROM otps WHERE id = :id")
    suspend fun getOtpById(id: String): OtpEntity?

    @Query("SELECT * FROM otps WHERE code = :code AND receivedAt >= :sinceTimestamp ORDER BY receivedAt DESC LIMIT 1")
    suspend fun getOtpByCodeRecent(code: String, sinceTimestamp: Long): OtpEntity?

    @Update
    suspend fun updateOtp(otp: OtpEntity)

    @Query("UPDATE otps SET isUsed = 1 WHERE id = :id")
    suspend fun markAsUsed(id: String)
}


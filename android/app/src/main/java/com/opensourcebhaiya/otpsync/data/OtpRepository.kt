package com.opensourcebhaiya.otpsync.data

import android.content.Context
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class OtpRepository(
    private val context: Context,
    private val settingsManager: SettingsManager,
    private val firebaseManager: FirebaseManager
) {
    private val db = AppDatabase.getDatabase(context)
    private val otpDao = db.otpDao()

    fun getAllOtps(): Flow<List<OtpEntity>> = otpDao.getAllOtps()

    fun getLatestOtpFlow(): Flow<OtpEntity?> = otpDao.getLatestOtpFlow()

    suspend fun fetchLatestOtp(): OtpEntity? = withContext(Dispatchers.IO) {
        otpDao.getLatestOtpSync()
    }

    suspend fun markAsUsed(id: String) = withContext(Dispatchers.IO) {
        val otp = otpDao.getOtpById(id)
        if (otp != null) {
            otpDao.updateOtp(otp.copy(isUsed = true))
        }
    }

    suspend fun deleteAllOtps() = withContext(Dispatchers.IO) {
        otpDao.deleteAll()
    }
}

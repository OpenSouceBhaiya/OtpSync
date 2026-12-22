package com.opensourcebhaiya.otpsync.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(entities = [OtpEntity::class], version = 5, exportSchema = false)
abstract class AppDatabase : RoomDatabase() {
    abstract fun otpDao(): OtpDao

    companion object {
        val insertMutex = kotlinx.coroutines.sync.Mutex()
        
        @Volatile
        private var INSTANCE: AppDatabase? = null

        private val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE otps ADD COLUMN sentToDevices TEXT DEFAULT NULL")
            }
        }

        fun getDatabase(context: Context): AppDatabase {
            val appContext = context.applicationContext ?: context
            return INSTANCE ?: synchronized(this) {
                INSTANCE?.let { return@synchronized it }

                // Initialize 16KB-aligned SQLCipher native library
                System.loadLibrary("sqlcipher")

                val prefs = try {
                    val masterKey = androidx.security.crypto.MasterKey.Builder(appContext)
                        .setKeyScheme(androidx.security.crypto.MasterKey.KeyScheme.AES256_GCM)
                        .build()
                    try {
                        androidx.security.crypto.EncryptedSharedPreferences.create(
                            appContext,
                            "db_secure_prefs",
                            masterKey,
                            androidx.security.crypto.EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                            androidx.security.crypto.EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
                        )
                    } catch (_: Exception) {
                        // Keystore/Tink corruption: wipe both corrupt prefs and unreadable encrypted DB file
                        appContext.getSharedPreferences("db_secure_prefs", Context.MODE_PRIVATE).edit().clear().commit()
                        appContext.deleteDatabase("otp_syncer_database")
                        androidx.security.crypto.EncryptedSharedPreferences.create(
                            appContext,
                            "db_secure_prefs",
                            masterKey,
                            androidx.security.crypto.EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                            androidx.security.crypto.EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
                        )
                    }
                } catch (_: Exception) {
                    val fallbackPrefs = appContext.getSharedPreferences("db_secure_prefs_fallback", Context.MODE_PRIVATE)
                    if (!fallbackPrefs.contains("db_passphrase") && !fallbackPrefs.contains("db_passphrase_enc")) {
                        appContext.deleteDatabase("otp_syncer_database")
                    }
                    fallbackPrefs
                }

                var dbPassphrase = if (prefs.contains("db_passphrase_enc")) {
                    unwrapFallbackSecret(appContext, prefs.getString("db_passphrase_enc", null))
                } else {
                    prefs.getString("db_passphrase", null)
                }
                if (dbPassphrase == null) {
                    dbPassphrase = java.util.UUID.randomUUID().toString() + java.util.UUID.randomUUID().toString()
                    val isFallback = !prefs.javaClass.name.contains("EncryptedSharedPreferences")
                    if (isFallback) {
                        val wrapped = wrapFallbackSecret(appContext, dbPassphrase)
                        prefs.edit().putString("db_passphrase_enc", wrapped).remove("db_passphrase").commit()
                    } else {
                        prefs.edit().putString("db_passphrase", dbPassphrase).commit()
                    }
                }

                val supportFactory = net.zetetic.database.sqlcipher.SupportOpenHelperFactory(dbPassphrase.toByteArray(Charsets.UTF_8))

                val instance = Room.databaseBuilder(
                    appContext,
                    AppDatabase::class.java,
                    "otp_syncer_database"
                )
                .openHelperFactory(supportFactory)
                .addMigrations(MIGRATION_4_5)
                .fallbackToDestructiveMigration()
                .build()
                INSTANCE = instance
                instance
            }
        }

        private fun deriveFallbackKey(context: Context): javax.crypto.spec.SecretKeySpec {
            val androidId = try {
                android.provider.Settings.Secure.getString(context.contentResolver, android.provider.Settings.Secure.ANDROID_ID) ?: "otpsync_dev"
            } catch (_: Exception) { "otpsync_dev" }
            val material = "${context.packageName}:$androidId:${android.os.Build.FINGERPRINT}"
            val hash = java.security.MessageDigest.getInstance("SHA-256").digest(material.toByteArray(Charsets.UTF_8))
            return javax.crypto.spec.SecretKeySpec(hash, "AES")
        }

        private fun wrapFallbackSecret(context: Context, secret: String): String {
            return try {
                val iv = ByteArray(12).also { java.security.SecureRandom().nextBytes(it) }
                val cipher = javax.crypto.Cipher.getInstance("AES/GCM/NoPadding")
                cipher.init(javax.crypto.Cipher.ENCRYPT_MODE, deriveFallbackKey(context), javax.crypto.spec.GCMParameterSpec(128, iv))
                val enc = cipher.doFinal(secret.toByteArray(Charsets.UTF_8))
                android.util.Base64.encodeToString(iv, android.util.Base64.NO_WRAP) + ":" + android.util.Base64.encodeToString(enc, android.util.Base64.NO_WRAP)
            } catch (_: Exception) { secret }
        }

        private fun unwrapFallbackSecret(context: Context, wrapped: String?): String? {
            if (wrapped.isNullOrBlank()) return null
            val parts = wrapped.split(":", limit = 2)
            if (parts.size != 2) return null
            return try {
                val iv = android.util.Base64.decode(parts[0], android.util.Base64.NO_WRAP)
                val enc = android.util.Base64.decode(parts[1], android.util.Base64.NO_WRAP)
                val cipher = javax.crypto.Cipher.getInstance("AES/GCM/NoPadding")
                cipher.init(javax.crypto.Cipher.DECRYPT_MODE, deriveFallbackKey(context), javax.crypto.spec.GCMParameterSpec(128, iv))
                String(cipher.doFinal(enc), Charsets.UTF_8)
            } catch (_: Exception) { null }
        }
    }
}

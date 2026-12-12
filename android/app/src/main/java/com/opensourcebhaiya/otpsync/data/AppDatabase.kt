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
                    if (!fallbackPrefs.contains("db_passphrase")) {
                        appContext.deleteDatabase("otp_syncer_database")
                    }
                    fallbackPrefs
                }

                var dbPassphrase = prefs.getString("db_passphrase", null)
                if (dbPassphrase == null) {
                    dbPassphrase = java.util.UUID.randomUUID().toString() + java.util.UUID.randomUUID().toString()
                    // Commit synchronously before SQLCipher opens/creates the DB file so key is never lost on early exit
                    prefs.edit().putString("db_passphrase", dbPassphrase).commit()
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
    }
}

# ─── ProGuard / R8 Optimization & Obfuscation Rules ───

# ── Project Data Models & Room Entities ──
-keep class com.opensourcebhaiya.otpsync.data.** { *; }
-keep class com.opensourcebhaiya.otpsync.ui.LinkedDevice { *; }
-keep class com.opensourcebhaiya.otpsync.data.OtpEntity { *; }
-keepclassmembers class com.opensourcebhaiya.otpsync.** {
    @androidx.room.* <fields>;
    @androidx.room.* <methods>;
}

# ── Android Room ──
-keep class * extends androidx.room.RoomDatabase
-dontwarn androidx.room.paging.**
-keep class androidx.room.** { *; }

# ── SQLCipher & SQLite ──
-keep class net.zetetic.** { *; }
-dontwarn net.zetetic.**
-keep class androidx.sqlite.** { *; }

# ── Google Gson ──
-keepattributes Signature
-keepattributes *Annotation*
-keep class com.google.gson.** { *; }
-keep class * implements com.google.gson.TypeAdapterFactory
-keep class * implements com.google.gson.JsonSerializer
-keep class * implements com.google.gson.JsonDeserializer

# ── Firebase Realtime Database ──
-keepattributes *Annotation*
-keepclassmembers class * {
    @com.google.firebase.database.PropertyName <fields>;
}
-keep class com.google.firebase.** { *; }
-dontwarn com.google.firebase.**

# ── Kotlin Coroutines & Reflection ──
-keepnames class kotlinx.coroutines.internal.MainDispatcherFactory {}
-keepnames class kotlinx.coroutines.CoroutineExceptionHandler {}
-keepclassmembernames class kotlinx.** {
    volatile <fields>;
}
-dontwarn kotlinx.coroutines.**

# ── AndroidX Security Crypto & Tink ──
-keep class androidx.security.crypto.** { *; }
-keep class com.google.crypto.tink.** { *; }
-dontwarn androidx.security.crypto.**
-dontwarn com.google.crypto.tink.**

# ── CameraX & MLKit Barcode Scanning ──
-keep class androidx.camera.** { *; }
-dontwarn androidx.camera.**
-keep class com.google.mlkit.** { *; }
-dontwarn com.google.mlkit.**

# ── OkHttp & Retrofit ──
-dontwarn okhttp3.**
-dontwarn okio.**
-dontwarn retrofit2.**
-keep class okhttp3.** { *; }
-keep interface okhttp3.** { *; }
-keep class retrofit2.** { *; }
-keepclasseswithmembers class * {
    @retrofit2.http.* <methods>;
}

# ── Android Compose ──
-keep class androidx.compose.material.icons.** { *; }
-dontwarn androidx.compose.**

# ── General AndroidX ──
-keep class androidx.** { *; }
-dontwarn androidx.**

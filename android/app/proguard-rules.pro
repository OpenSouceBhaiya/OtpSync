# ─── ProGuard / R8 Optimization & Obfuscation Rules ───

# Preserve stack trace line numbers & annotations while allowing full R8 shrinking/obfuscation
-keepattributes Signature,InnerClasses,EnclosingMethod,SourceFile,LineNumberTable,*Annotation*
-keep @androidx.annotation.Keep class * { *; }
-keepclassmembers class * {
    @androidx.annotation.Keep *;
}

# Preserve JNI native entry points (SQLCipher, ML Kit, CameraX)
-keepclasseswithmembernames,includedescriptorclasses class * {
    native <methods>;
}

# ── Project Data Models, Encrypted Storage & Room Entities ──
-keep class com.opensourcebhaiya.otpsync.data.** { *; }
-keep class com.opensourcebhaiya.otpsync.ui.LinkedDevice { *; }
-keepclassmembers class com.opensourcebhaiya.otpsync.** {
    @androidx.room.* <fields>;
    @androidx.room.* <methods>;
}

# ── Android Room ──
-keep class * extends androidx.room.RoomDatabase { *; }
-dontwarn androidx.room.paging.**

# ── SQLCipher & SQLite ──
-keep class net.zetetic.** { *; }
-dontwarn net.zetetic.**
-keepclassmembers class net.sqlcipher.** { *; }
-dontwarn net.sqlcipher.**

# ── Firebase Realtime Database & Auth ──
-keepclassmembers class * {
    @com.google.firebase.database.PropertyName <fields>;
    @com.google.firebase.database.Exclude <fields>;
}
-dontwarn com.google.firebase.**

# ── Kotlin Coroutines & Reflection ──
-keepnames class kotlinx.coroutines.internal.MainDispatcherFactory {}
-keepnames class kotlinx.coroutines.CoroutineExceptionHandler {}
-keepclassmembers class kotlinx.** {
    volatile <fields>;
}
-dontwarn kotlinx.coroutines.**

# ── AndroidX Security Crypto & Google Tink (Protobuf reflection) ──
-keep class androidx.security.crypto.** { *; }
-keep class com.google.crypto.tink.shaded.protobuf.** { *; }
-keepclassmembers class * extends com.google.crypto.tink.shaded.protobuf.GeneratedMessageLite { *; }
-dontwarn androidx.security.crypto.**
-dontwarn com.google.crypto.tink.**

# ── CameraX, ML Kit & Biometric (Rely on AAR consumer rules + safe JNI keeps) ──
-keepclassmembers class * extends androidx.biometric.BiometricPrompt$AuthenticationCallback { *; }
-dontwarn androidx.camera.**
-dontwarn com.google.mlkit.**

# ── Compose UI 1.6.x + Lifecycle 2.8.x LocalLifecycleOwner reflection bridge ──
-keep class androidx.compose.ui.platform.AndroidCompositionLocals_androidKt {
    public static *** getLocal*();
}
-keep class androidx.lifecycle.compose.LocalLifecycleOwnerKt { *; }

# ── OkHttp ──
-dontwarn okhttp3.**
-dontwarn okio.**
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**

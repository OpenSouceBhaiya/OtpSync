# Security Audit & Vulnerability Log

## Scan Summary
- **Date of Scan**: 2026-11-30
- **Scan Scope**: Full repository security audit
  - **Folders Scanned**: `android/app/src/main/`, `android/app/src/playstore/`, `extension/`, `Public Launch/`, root configs
  - **Files Audited**:
    - `android/app/src/main/AndroidManifest.xml`
    - `android/app/src/playstore/AndroidManifest.xml`
    - `android/app/build.gradle.kts`
    - `android/app/proguard-rules.pro`
    - `android/app/src/main/res/xml/network_security_config.xml`
    - `android/app/src/main/java/com/opensourcebhaiya/otpsync/receiver/SmsReceiver.kt`
    - `android/app/src/main/java/com/opensourcebhaiya/otpsync/service/OtpNotificationListenerService.kt`
    - `android/app/src/main/java/com/opensourcebhaiya/otpsync/ui/TransparentClipboardActivity.kt`
    - `android/app/src/main/java/com/opensourcebhaiya/otpsync/data/FirebaseManager.kt`
    - `android/app/src/main/java/com/opensourcebhaiya/otpsync/data/OtpExtractor.kt`
    - `android/app/src/main/java/com/opensourcebhaiya/otpsync/utils/FileLogger.kt`
    - `extension/manifest.json`
    - `extension/content.js`
    - `extension/popup.js`
    - `extension/background.js`
    - `firebase-security-rules.json`
    - `.gitignore`
    - Git commit history for leaked secrets/keys

---

## Issues Identified & Status

### 1. [HIGH] Unprotected Exported BroadcastReceiver (`SmsReceiver`)
- **Location**: `android/app/src/main/AndroidManifest.xml`
- **Vulnerability**: `SmsReceiver` had `android:exported="true"` without requiring `android:permission="android.permission.BROADCAST_SMS"`. Malicious apps on the same device could forge SMS broadcasts to inject fake OTPs.
- **Fixed On**: 2026-11-30
- **Action**: Enforced `android:permission="android.permission.BROADCAST_SMS"` so only the Android telephony system can deliver broadcasts.

### 2. [HIGH] DOM Cross-Site Scripting (XSS) in Content Script
- **Location**: `extension/content.js`
- **Vulnerability**: Untrusted sender and OTP strings received from notifications were directly concatenated into `toast.innerHTML`. Since content scripts run within the active webpage context, an attacker could craft an SMS with HTML/JS payloads to execute code in sensitive sites (banking, email).
- **Fixed On**: 2026-11-30
- **Action**: Refactored in-page toast creation to use `textContent` node assignments instead of innerHTML template strings.

### 3. [MEDIUM] Unescaped User Content in Extension Popup
- **Location**: `extension/popup.js`
- **Vulnerability**: OTP code and sender name in history items were injected directly via `div.innerHTML`.
- **Fixed On**: 2026-11-30
- **Action**: Implemented `escapeHtml()` and sanitized all dynamic variables before insertion.

### 4. [HIGH] Sensitive Cleartext OTP Logging to Logcat and Extension Console
- **Locations**:
  - `android/app/src/main/java/com/opensourcebhaiya/otpsync/receiver/SmsReceiver.kt`
  - `android/app/src/main/java/com/opensourcebhaiya/otpsync/service/OtpNotificationListenerService.kt`
  - `android/app/src/main/java/com/opensourcebhaiya/otpsync/ui/TransparentClipboardActivity.kt`
  - `extension/background.js`
- **Vulnerability**: Plaintext OTP values were printed to system Logcat and background service worker console.
- **Fixed On**: 2026-11-30
- **Action**: Masked OTP values in logs with `[hidden]` or logged length only.

### 5. [MEDIUM] Missing Obfuscation & Resource Shrinking on Release Builds
- **Location**: `android/app/build.gradle.kts`, `android/app/proguard-rules.pro`
- **Vulnerability**: Release binaries were previously compiled with `isMinifyEnabled = false`, leaving code decompileable.
- **Fixed On**: 2026-11-30
- **Action**: Enabled `isMinifyEnabled = true` and `isShrinkResources = true` with comprehensive keep rules for Room, SQLCipher, Coroutines, and Firebase. All release builds compiled and verified cleanly.

---

## Open Items / Needs User Decision
- *(None. All identified critical, high, and medium issues resolved and verified.)*

---

## Mistakes Never to Repeat
- *(None recorded yet. Rules added here if user flags any mistake.)*

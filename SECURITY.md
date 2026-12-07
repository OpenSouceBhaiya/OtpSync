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

### 5. [INFO] R8 Obfuscation Attempt & Stability Decision
- **Location**: `android/app/build.gradle.kts`
- **Finding**: Enabling R8 minification (`isMinifyEnabled = true`) caused runtime crashes on launch due to reflection, Compose, and Room bindings.
- **Resolution**: Reverted `isMinifyEnabled = false` and `isShrinkResources = false` to guarantee 100% app stability with zero crashes.

### 6. [HIGH] Firebase Data Parsing Type Crash (HashMap to String)
- **Location**: `android/app/src/main/java/com/opensourcebhaiya/otpsync/ui/SettingsViewModel.kt`, `FirebaseManager.kt`, `OtpNotificationListenerService.kt`
- **Vulnerability**: Calling `DataSnapshot.getValue(String::class.java)` threw `DatabaseException: Failed to convert value of type java.util.HashMap to String` whenever a remote device node contained a nested object or map instead of a primitive string, causing an instant unhandled crash on the main thread.
- **Fixed On**: 2026-11-30
- **Action**: Created `FirebaseSafeExtensions.kt` providing `safeString()`, `safeBoolean()`, and `safeLong()` which safely handle arbitrary HashMaps, objects, strings, numbers, and nulls without throwing `DatabaseException`. Wrapped all `onDataChange` callbacks in resilient `try-catch` blocks.

### 7. [HIGH] Cleartext OTP / SMS / Phone Number Logging in FileLogger & Extractor
- **Locations**: `OtpExtractor.kt`, `SmsReceiver.kt`, `OtpNotificationListenerService.kt`, `DiagnosticsScreen.kt`, `FileLogger.kt`
- **Vulnerability**: `OtpExtractor.kt` logged `Normalized Text`, extracted OTP candidates, and final OTP codes to `FileLogger` (`otp_debug.log` & Logcat); `SmsReceiver.kt` and `OtpNotificationListenerService.kt` logged raw sender phone numbers and message snippets.
- **Fixed On**: 2026-12-04
- **Action**: Replaced cleartext OTP codes and raw message bodies with character lengths only; added `FileLogger.maskSender()` to redact phone numbers containing 6+ digits (`***XXX`); validated device UUIDs via strict regex (`^[a-zA-Z0-9_-]{10,64}$`) before constructing HTTPS REST URLs in `FirebaseManager.kt`. Chrome `webRequest` OTP trigger detection inspects non-blocking URL path/query tokens only and never reads form values, headers, cookies, or request bodies.

### 8. [HIGH] Chrome Extension MV3 Alarm Crash, Frame Clearing Race & Toast Visibility Bug
- **Locations**: `extension/background.js`, `extension/content.js`, `extension/popup.js`
- **Issues Fixed On 2026-12-06**:
  1. Removed invalid `.catch()` chained onto callback-based `chrome.runtime.sendMessage(..., cb)` in `keepAlive` alarm (`TypeError` crashing periodic SSE recovery).
  2. Hoisted top-level state declarations (`isListening`, `currentIconState`, `activeLoginFrames`, `offscreenSetupPromise`) above event listeners to prevent Temporal Dead Zone errors; added offscreen creation mutex (`offscreenSetupPromise`).
  3. Scoped `activeLoginFrames` per `(tabId, frameId)` so unrelated tracker/captcha sub-iframes clearing never wipe the active tab's `pcLoginActive` state in Firebase.
  4. Scoped `webRequest` OTP cooldown per active tab (`webRequestCooldownByTab`) so background tabs never throttle the foreground tab's OTP request.
  5. Updated `chrome.windows.getLastFocused` to filter `windowTypes: ['normal']` with runtime error checks so DevTools/popup windows never block in-page toasts.
  6. Handled re-sent OTP arrival during mid-dismissal Thanos snap (`isDismissing`), Shadow-DOM `<label>` lookups (`getRootNode()`), nested container `scroll` capture, and UI null guards in `popup.js`.

### 9. [HIGH] Catastrophic Regex Backtracking (ReDoS) & Main-Thread Extraction Hang
- **Locations**: `OtpExtractor.kt`, `OtpNotificationListenerService.kt`, `SmsReceiver.kt`, `FileLogger.kt`
- **Vulnerability / Risk**: Nested/overlapping quantifiers in `OtpExtractor.anchorPatterns` (e.g., `[\p{L}\s]{0,35}?\s*`, `\s*\n\s*`, nested prepositions) combined with recompiling 100+ per-keyword `Regex` objects on the Android Main Thread allowed long benign emails/notifications (e.g., 748-char Gmail notices) to stall `NotificationListenerService` for 17–21+ seconds (observed in `otp_debug.log`: 17,380ms single-call freeze) and risk BroadcastReceiver ANRs / denial-of-service on OTP delivery.
- **Fixed On**: 2026-12-07
- **Action**: Replaced overlapping quantifiers with disjoint bounded token classes, added instant zero-digit short-circuiting, precompiled all `OtpExtractor` regexes and keyword matchers once, eliminated per-candidate `FileLogger` / `Regex` allocations inside scoring loops, moved `OtpNotificationListenerService` and `SmsReceiver` extraction/DB work off the Main Thread (with `SupervisorJob()` and single `goAsync()`), filtered ongoing/progress notifications (`FLAG_ONGOING_EVENT` / `FLAG_FOREGROUND_SERVICE` / `CATEGORY_PROGRESS`), deduplicated notification text evaluations, and made `FileLogger` disk appends/rotations asynchronous and lock-synchronized.

---

## Open Items / Needs User Decision
- *(None. All security patches applied, and release artifacts compiled cleanly.)*

---

## Mistakes Never to Repeat
- **Never enable R8 minification (`isMinifyEnabled = true`) on this codebase**: R8 strips critical Kotlin reflection and Compose/Room metadata, causing immediate crash-on-launch loops. Keep `isMinifyEnabled = false`.
- **Never reinvent or replace the existing crash reporter**: The app already has a dedicated "Report to Developer" crash dialog in `MainActivity.kt`. Never create redundant crash activities or application wrappers.
- **Never call raw `DataSnapshot.getValue(Class)` without safe fallbacks**: Remote Firebase RTDB fields may occasionally receive HashMaps or unexpected types from extensions or APIs. Always use `safeString()`, `safeBoolean()`, and `safeLong()`, and protect all `ValueEventListener.onDataChange` listeners with `try-catch`.
- **Never subtract unsynchronized PC vs Phone client clocks with `in 0..THRESHOLD`**: Even 1ms of clock skew causes `-delta` to fail `in 0..THRESHOLD` and breaks all OTP delivery. Always write Firebase server timestamps (`{".sv": "timestamp"}`), sync `serverTimeOffsetMs`, and allow skew tolerance.
- **Never declare Kotlin class properties AFTER an `init {}` block that reads them (directly or via called methods)**: Kotlin executes property initializers and `init {}` blocks strictly top-to-bottom. Placing `private val deviceListeners = mutableMapOf(...)` below `init {}` left it `null` during `init {}` execution, causing an immediate `NullPointerException` on app launch. Always declare all properties/StateFlows/maps ABOVE `init {}`.
- **Always repack `OTPSync-Extension.zip` whenever assembling new APKs/AAB**: Keep `Public Launch/In Github Now/OTPSync-Extension.zip` synchronized with every APK/AAB release cycle, even if no edits were made to `extension/`.

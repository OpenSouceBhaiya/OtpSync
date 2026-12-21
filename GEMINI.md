# OTP Sync — Project & Release Rules

- Always respond to the user strictly in English.
- Keep `versionCode = 1`, `versionName = "1.0.0"`, and `isMinifyEnabled = false` in `android/app/build.gradle.kts` unless explicitly asked to bump versions.
- Whenever rebuilding the Android release APKs/AAB (`developerRelease`, `githubRelease`, `playstoreRelease`), **always** repack `extension/` into `Public Launch/In Github Now/OTPSync-Extension.zip` in the same build step (even if extension files were not edited) so `OTPSync.apk` and `OTPSync-Extension.zip` share a matching modified timestamp.
- Whenever publishing build artifacts, upload **only** `OTPSync.apk` and `OTPSync-Extension.zip` (never `OTPSync-Developer.apk`, `OTPSync-PlayStore.apk`, or `OTPSync.aab`) to **both**:
  1. Vercel Blob (`otpsync-releases`)
  2. The existing GitHub Release tag **`v1.0.0`** on `OpenSouceBhaiya/OtpSync` (`--clobber` overwrite in place; do not create new release tags unless explicitly asked)
  via `powershell -ExecutionPolicy Bypass -File .\scripts\upload-vercel-releases.ps1`.
- Before committing and pushing to `origin main`, inspect `git status` and ensure no temporary, scratch, log, or secret (`.env`, keystore) files are included.

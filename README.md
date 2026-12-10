<div align="center">
  <img src="extension/icon128.png" alt="OTP Sync Logo" width="120" />
  <h1>OTP Sync</h1>
  <p><strong>A Local-First, Zero-Knowledge OTP Synchronization Utility</strong></p>

  [![License: GPL v3](https://img.shields.io/badge/License-GPLv3-blue.svg)](https://www.gnu.org/licenses/gpl-3.0)
  [![Platform: Android](https://img.shields.io/badge/Platform-Android-green.svg)]()
  [![Browser: Chrome](https://img.shields.io/badge/Browser-Chrome/Edge-yellow.svg)]()
  [![Website](https://img.shields.io/badge/Website-OpenSourceBhaiya-orange)](https://opensourcebhaiya.com/)

</div>

<br />

OTP Sync is a privacy-first, open-source tool designed to securely beam incoming One-Time Passwords (OTPs) from your Android device directly to your PC's clipboard. It works instantly by scraping notifications natively on your device without polling APIs or requiring account logins.

Unlike traditional cloud-sync applications, OTP Sync operates on a strict **Local-First, Zero-Knowledge** architecture. Your OTPs and sensitive data are processed locally and are never stored on any server.

---

## 🚀 Key Features

* **⚡ Lightning Fast Sync:** Beams OTPs from your phone to your PC clipboard the millisecond they arrive.
* **🔒 Military-Grade Encryption:** Utilizes AES-256-GCM End-to-End Encryption. Only your paired PC has the keys required to decrypt the payload.
* **🕵️ Zero-Knowledge Architecture:** Firebase is utilized strictly as a transient, real-time relay. Encrypted packets auto-expire within 30 seconds (or immediately on pickup) and are completely unreadable by our systems or any third-party.
* **🌐 19 Languages Supported:** Fully localized across 19 languages (English, Hindi, Spanish, French, German, Portuguese, Russian, Japanese, Chinese, Arabic, Italian, Indonesian, Turkish, Korean, Bengali, Marathi, Telugu, Tamil, Gujarati) with instant language syncing between phone and browser extension.
* **🧠 Advanced Multilingual OTP Extraction:** High-accuracy natural language code extraction engine supporting multilingual SMS/email templates across 17+ languages with adversarial decoy rejection.
* **🎨 Seamless UI/UX:** Enjoy Mac-style slide-in notifications on your PC whenever an OTP is securely copied, keeping you in the flow.
* **🔋 Battery Optimized:** Leverages the native Android Notification Listener to instantly detect OTPs without polling, saving your battery life.

---

## 📥 Installation & Setup

### 1. Android Application
1. Download the latest `OTPSync.apk` from the [Releases page](../../releases) (or `Public Launch/In Github Now/`), or install via Google Play.
2. Install the application on your Android device.
3. Grant **Notification Access** when prompted to allow the app to detect incoming OTPs.

### 2. Browser Extension (PC)
1. Download `OTPSync-Extension.zip` from the [Releases page](../../releases) (or `Public Launch/In Github Now/`) and extract the folder.
2. Open your chromium-based browser (Chrome, Edge, Brave, etc.) and navigate to `chrome://extensions`.
3. Enable **Developer Mode** (usually a toggle in the top right).
4. Click **Load unpacked** and select the folder you just extracted.

### 3. Pairing Your Devices
1. Click the OTP Sync extension icon in your browser to reveal your unique QR code.
2. Open the OTP Sync app on your Android device, navigate to the **Devices** tab, and scan the QR code.
3. You are now securely paired via End-to-End Encryption!

---

## ⚠️ Known Limitations

### Android 15 & RCS Business Messages
On newer Android versions (Android 15+), the operating system introduces a security feature that **actively redacts OTPs** appearing in notifications. The OS replaces the actual code with the text `"Sensitive notification content hidden"`. 

This redaction completely blocks third-party apps from extracting OTPs that arrive via **RCS Business Messaging** (e.g., from Google or Microsoft with the blue verified checkmark). Because RCS bypasses the standard SMS broadcast receiver, the `NotificationListenerService` is the only way to read them, and it is blinded by the OS.

**The Workaround:** 
To allow OTP Sync to extract these messages, you must force them to arrive as standard SMS:
1. Open the **Google Messages** app.
2. Go to **Messages settings** > **RCS chats**.
3. Toggle off **Turn on RCS chats**. 

When sent as standard SMS, the messages are intercepted securely at the hardware level via `SmsReceiver` *before* the notification system redacts them, allowing instant sync to your PC.

---

## 🛡️ Privacy & Security

We believe your data is yours alone. For a detailed breakdown of our security practices, encryption methods, and threat models, please refer to our [SECURITY.md](SECURITY.md).

---

## 🤝 Contributing

We welcome contributions from the open-source community! Whether it's a bug fix, a new feature, or a documentation improvement, your help is appreciated. Please read our [CONTRIBUTING.md](CONTRIBUTING.md) for guidelines on how to get started.

---

## 📝 License

This project is licensed under the **GNU General Public License v3.0 (GPLv3)**. 

You are completely free to use, modify, and distribute this software. However, any derivative works, modifications, or applications based on this codebase **must also be open-source under the same GPLv3 license**. This legally ensures OTP Sync remains open and cannot be taken, closed-source, or monetized by proprietary corporations.

See the [LICENSE](LICENSE) file for the full legal text.

---

<div align="center">
  <p>Maintained with ❤️ by <strong>OpenSourceBhaiya</strong></p>
  <a href="https://opensourcebhaiya.com/">Visit our Website</a> | <a href="https://www.opensourcebhaiya.com/legal/terms-of-service#s9">Privacy Policy &amp; Terms</a> | <a href="https://opensourcebhaiya.com/contact">Contact Us</a> | <a href="https://opensourcebhaiya.com/bug-report">Report a Bug</a>
</div>

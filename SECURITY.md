# Security & Privacy Architecture

OpenCircle is built around **data minimization, local-first storage, strong platform cryptography, and honest legal/ethical boundaries**.

## 1. Credential Protection
- User-supplied Bearer tokens are encrypted via **Android Keystore (`AES/GCM/NoPadding`, 256-bit key, random 12-byte IV per encryption, 128-bit authentication tag)** before persistence in `opencircle_secure_creds`.
- Plaintext tokens are **never** written to disk, **never** displayed in full in the UI (`secr••••1234` masked previews only), and **never** logged.
- One-tap **"Wipe Stored Tokens & Return to Demo"** clears both Life360 and custom endpoint tokens immediately.
- Zero hardcoded secrets, API keys, or proprietary OAuth client secrets exist anywhere in the codebase.

## 2. Network Security
- `android:usesCleartextTraffic="false"` and `res/xml/network_security_config.xml` explicitly forbid unencrypted HTTP and trust only system certificate authorities (no certificate pinning bypass, no trust-all `X509TrustManager`).
- Custom self-hosted endpoints are validated to require `https://`.
- Requests send a transparent `User-Agent: OpenCircle-Android/0.1.0` header rather than spoofing the proprietary Life360 binary.

## 3. Backup & Data Extraction Rules
- `android:allowBackup="false"` on `<application>`.
- `backup_rules.xml` and `data_extraction_rules.xml` explicitly exclude `opencircle_secure_creds.xml` and `opencircle.db` from cloud backup and device transfer.

## 4. Permission Minimization Audit

| Permission | Life360 v26.48.0 | OpenCircle v0.1.0 |
|---|---|---|
| Total declared permissions | **51** | **10** app-declared (`INTERNET`, `ACCESS_NETWORK_STATE`, `POST_NOTIFICATIONS`, `ACCESS_COARSE_LOCATION`, `ACCESS_FINE_LOCATION`, `ACCESS_BACKGROUND_LOCATION`, `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_LOCATION`, `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS`, `RECEIVE_BOOT_COMPLETED` for opt-in background live sharing) |
| `INTERNET`, `ACCESS_NETWORK_STATE` | Yes | Yes |
| `POST_NOTIFICATIONS` | Yes | Yes (optional alerts & sharing notice) |
| `ACCESS_COARSE_LOCATION`, `ACCESS_FINE_LOCATION`, `ACCESS_BACKGROUND_LOCATION` | Yes | Yes (opt-in only when sharing own location) |
| `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_LOCATION` | Yes | Yes (persistent visible notice with Stop button) |
| `ACTIVITY_RECOGNITION` | Yes | **Removed** |
| `AD_ID`, `ACCESS_ADSERVICES_*` | Yes | **Removed** |
| `CAMERA`, `RECORD_AUDIO`, `READ_CONTACTS`, `CALL_PHONE` | Yes | **Removed** |
| `DETECT_SCREEN_CAPTURE`, `DETECT_SCREEN_RECORDING` | Yes | **Removed** |
| `BLUETOOTH_*`, `NFC`, `BILLING` | Yes | **Removed** |

## 5. In-App WebView Login Security
- Users enter their email/phone, password, and OTP directly on the official `https://www.life360.com/login` page; OpenCircle never receives or stores the password.
- The JavaScript message bridge (`OpenCircleBridge`) and document-start hook are exposed **exclusively** to `https://www.life360.com` and `https://life360.com` via `WebViewCompat.addWebMessageListener` and `addDocumentStartJavaScript`.
- Immediately after capturing the session `access_token`, OpenCircle wipes all WebView cookies, Web Storage data, and cache, then encrypts the token in Android Keystore (`AES/GCM/NoPadding`).
- OpenCircle does **not** override the WebView or OkHttp `User-Agent` to imitate the official Life360 app.

## 6. User Consent & Ethical Use
- A first-launch **Privacy Consent Dialog** clearly explains local storage, Demo Mode vs. experimental live token mode, and requires the user to access only accounts and location data they are authorized to view.
- OpenCircle does **not** bypass authentication, multi-factor challenges, CAPTCHAs, rate limits, TLS validation, or Cloudflare WAF bot checks.

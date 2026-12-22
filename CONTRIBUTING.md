# Contributing to OpenCircle

Thank you for your interest in contributing to **OpenCircle**!

## Guidelines

1. **Privacy & Ethics First**: Never commit API keys, tokens, proprietary APK files (`*.apkm`/`*.apk`), or extracted client secrets. Do not submit pull requests that bypass authentication, MFA, CAPTCHAs, TLS validation, or Cloudflare bot protection.
2. **Code Style**: Follow official Kotlin conventions (`kotlin.code.style=official`) and keep UI strings in English.
3. **Modularity**: Keep provider-specific code inside `:network` and `:life360-adapter`, and keep UI layers strictly dependent on `:core` domain models.
4. **Testing**: Add or update JVM unit tests for behavioral changes and verify:
   ```bash
   ./gradlew testDebugUnitTest assembleDebug --no-daemon
   ```

## Reporting Issues

Please open an issue at https://github.com/Zeyrox77/OpenCircle/issues with your Android version, device model, app version, and steps to reproduce (redact any tokens or personal coordinates).

## License

By contributing, you agree that your contributions will be licensed under the **GNU General Public License v3.0 or later (GPL-3.0-or-later)**.

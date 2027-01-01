# Contributing to The Watcher

Thank you for helping keep **The Watcher** free, private, and effective for everyone!

## Core Design Invariants (Please Preserve)
1. **100% Local & Private:** Zero cloud telemetry, zero external analytics, zero accounts. All local captures and logs must remain encrypted at rest via `LocalCryptoStore` (fail-closed).
2. **Extend-Only Locks:** Once a user arms a time-lock, settings may only be tightened or extended—never weakened or shortened—and locks must resist system clock tampering.
3. **Three Independent Layers:** Layer 0 (Local DNS), Layer 1 (App/URL Guard), and Layer 2/3 (Visual + OCR) operate independently so bypassing one does not disable the others.
4. **Opt-In Permanent Friction:** High-friction shields like **Settings Tamper Guard** must remain **OFF by default** on fresh installs and require explicit user confirmation (`CONFIRM`).
5. **Blacklist Always Wins:** Whitelisted apps may never override blacklisted apps, scheduled locked apps, or web browsers.

## Local Development Setup
1. Install **JDK 17**, **Android SDK (Platform 35)**, and **Gradle 8.9+**.
2. Run unit tests:
   ```bash
   gradle testDebugUnitTest --no-daemon
   ```
3. Build a debug APK:
   ```bash
   gradle assembleDebug --no-daemon
   ```
4. Never commit `.jks` signing keys, `local.properties`, screenshots, logs, or `.db` dumps.

## Submitting Pull Requests
- Keep PRs focused and include unit tests in `app/src/test/java/com/hawkii/jevwatcher/NsfwGuardEngineTest.kt` for any new guard or lock rules.
- Use synthetic examples only in tests and documentation.


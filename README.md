# The Watcher (Android)

[![License: MIT](https://img.shields.io/badge/License-MIT-F4E426.svg)](LICENSE)
[![Platform: Android 8.0+](https://img.shields.io/badge/Android-8.0%2B%20(API%2026%2B)-22C55E.svg)](#installing-on-any-android-phone-2-minutes-no-pc-needed)
[![100% Local](https://img.shields.io/badge/Privacy-100%25%20On--Device%20%7C%20Zero%20Cloud-E85D04.svg)](PRIVACY.md)
[![APK Downloads](https://img.shields.io/github/downloads/HawkiiSpyder/the-watcher-android/total?color=F4E426&label=APK%20Downloads)](https://github.com/HawkiiSpyder/the-watcher-android/releases/latest)

**The Watcher** is a **100% local, privacy-first, free & open-source** Android digital guardian and TimeLock app.  
It helps you block explicit content, lock distracting apps on custom schedules, and stick to your personal commitments—with **no accounts, no subscriptions, no ads, and zero cloud servers**.

> **Multi-Platform Roadmap:** Android (`v1.0.0`) launches first! Companion **Linux** and **Windows** desktop versions are built and queued for upcoming public releases.

---

## Screenshots

| Home & Live Shields | 8-Item Master Lock & Setup | Custom Blocklist & Gallery Shuffle | About The Watcher |
| :---: | :---: | :---: | :---: |
| ![Home Dashboard](docs/screenshots/home.png) | ![Setup & Master Lock](docs/screenshots/setup.png) | ![Blocklist & Gallery Shuffle](docs/screenshots/schedules.png) | ![About The Watcher](docs/screenshots/about.png) |

---

## Why Use The Watcher?
- **Three Independent Local Layers:**
  - **Layer 0 — Local DNS Sinkhole (`VpnService`):** Concurrent 12-thread DNS filter on Wi-Fi & 5G/LTE returning instant `NXDOMAIN` (`< 1 ms`) while normal IPv4/IPv6 traffic stays at native speed. Auto-restarts on reboot when enabled or locked.
  - **Layer 1 — App-Launch & Browser-URL Guard (`< 5 ms`):** Blocks restricted apps when launched and restricted domains when opened in a browser—while ignoring passive links sitting inside notes or chats.
  - **Layer 2 & 3 — Local Visual (`NudeNet 320n.onnx`) + Offline OCR (`ML Kit`):** Runs 100% locally via Android 11+ `AccessibilityService.takeScreenshot()` (zero-tap reboot auto-start) with bypass-proof frame-diff battery saving.
- **Lockable Schedules (Any Day & Time):** Create custom Work, Study, Late-Night, or Weekend schedules, pick apps locked during active schedules, and arm an extend-only **Schedule Undo-Lock** (`1h / 24h / 7d / 30d`).
- **Optional Profile-Addition Guard (Time-Lockable):** **OFF by default** on fresh installs. Enable in **⚙️ Setup** to stop the common "create a guest/second user profile" bypass, with its own extend-only Time-Lock (`1h / 24h / 7d / 30d`).
- **Opt-In Settings Tamper Guard (Flexible Timers):** **OFF by default** on fresh installs. Opt in by typing **`CONFIRM`** and choose **1 Hour, 24 Hours, 3 Days, 7 Days, 30 Days, or Permanent**.
- **8-Item Extend-Only Master Lock (Clock-Tamper Resistant):** Independently lock or Master-Lock DNS, Custom Blocklist Removals, Schedules, Profile-Addition Guard, Cooldown, Scan Speed, Amber Policy, and Device Owner Release. Backed by dual wall-clock + monotonic `elapsedRealtime` + `BOOT_COUNT` deadlines.
- **Cooldown Overlay Gallery Photo Shuffle:** Pick favorite photos (family, goals, memories) or shuffle your local gallery with smooth crossfades behind a dark glass scrim whenever a cooldown pauses you.
- **Anti-Bypass Safe App Whitelist:** Phone & Emergency Calls are always safe; blacklisted apps, scheduled apps, and browsers can **never** be whitelisted.
- **Encrypted Local Storage & Auto-Declutter:** Hardware-backed Android Keystore AES-256-GCM encryption (fail-closed) for `.enc` thumbnails and SQLite log reasons, plus optional **Results-Only** and **Metadata-Only** modes.

---

## Installing on Any Android Phone (2 Minutes, No PC Needed)
1. Download **`app-release.apk`** from the [GitHub Releases](../../releases) page and tap to install.
2. Open **The Watcher**—the built-in **3-Step Quick Setup Wizard** walks you through:
   - **Step 1 (Android 13+):** Unlocking *"Restricted settings"* (`App Info → ⋮ top-right → Allow restricted settings`).
   - **Step 2:** Enabling **The Watcher Guard** in Accessibility Settings.
   - **Step 3:** Enabling the **Local Network Shield (DNS)** *(keep "Block connections without VPN" OFF in Android VPN settings)*.
3. Open **⚙️ Setup** to configure your Custom Blocklist, Lockable Schedules, Gallery Shuffle Overlay, and optional Time-Locks.

See [INSTALL_GUIDE.md](INSTALL_GUIDE.md) (or plain-text [INSTALL_GUIDE.txt](INSTALL_GUIDE.txt)) for a step-by-step walkthrough.

---

## Honest Threat Model & Optional Device Owner Mode
The Watcher is designed for **strong impulse friction and personal commitment**, not irreversible device lockouts:

- **Default Baseline (Basic Device Admin + Optional Tamper Guard):**
  - Blocks everyday impulsive weakening: uninstalling, force-stopping, disabling Accessibility/Device Admin, adding new profiles, changing the system clock while locked, or loosening time-locked settings.
  - **Known limits without Device Owner:** Rebooting into Android Safe Mode disables third-party Accessibility Services, and a PC with USB debugging can run `adb uninstall`.
- **Optional Stronger Layer — Top-Level Device Owner Mode:**
  - Enable via one-time ADB (requires removing Google accounts first, then signing back in afterward):
    ```bash
    adb shell dpm set-device-owner com.hawkii.jevwatcher/.admin.JevDeviceAdminReceiver
    ```
  - Then tap **Apply OS-Level Lock** in **⚙️ Setup** to restrict Safe Mode (`DISALLOW_SAFE_BOOT`), USB debugging (`DISALLOW_DEBUGGING_FEATURES`), VPN changes (`DISALLOW_CONFIG_VPN`), adding new users (`DISALLOW_ADD_USER`), and uninstallation (`setUninstallBlocked`).
  - **Escape Hatch:** Even with Device Owner enabled, a full factory reset clears everything.

---

## Building From Source
1. Requirements: **JDK 17**, **Android SDK (Platform 35)**, and **Gradle 8.9+**.
2. Verify `app/src/main/assets/320n.onnx` (NudeNet 320n ONNX model) is present.
3. Run unit tests and build:
   ```bash
   gradle testDebugUnitTest assembleDebug --no-daemon
   ```

---

## Support Free & Open-Source Development (Optional)
**The Watcher** is and will remain **100% free and open-source** with zero paywalls, zero ads, and zero tracking.  
If this project has helped you stay focused or break unwanted habits, you can optionally support ongoing **Android, Linux, and Windows** development via the **Sponsor** button at the top of this repository (see [`.github/FUNDING.yml`](.github/FUNDING.yml)).

---

## Privacy, Security & Contributing
- **Privacy Policy:** [PRIVACY.md](PRIVACY.md)
- **Security & Threat Model:** [SECURITY.md](SECURITY.md)
- **Contributing Guide:** [CONTRIBUTING.md](CONTRIBUTING.md)
- **Code of Conduct:** [CODE_OF_CONDUCT.md](CODE_OF_CONDUCT.md)
- **Changelog:** [CHANGELOG.md](CHANGELOG.md)
- **License:** [MIT License](LICENSE)

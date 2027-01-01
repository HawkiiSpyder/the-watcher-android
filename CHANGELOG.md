# Changelog

All notable changes to **The Watcher (Android)** are documented here.

## [1.0.0] — Initial Public Open-Source Release
### Added
- **Three Independent Local Guard Layers:**
  - Layer 0: Concurrent 12-thread on-device Local DNS Sinkhole (`VpnService`) with instant `NXDOMAIN`, IPv4/IPv6 bypass, and boot auto-restart.
  - Layer 1: Real-time App-Launch & Browser-URL Guard (ignores passive links in notes and chats).
  - Layer 2/3: Bundled local `NudeNet 320n.onnx` + offline `ML Kit` OCR with bypass-proof frame-diff battery saving and Android 11+ zero-tap reboot auto-start.
- **Lockable Schedules (Any Day & Time):** Create custom Work, Study, Late-Night, or Weekend schedules with an independent extend-only **Schedule Undo-Lock**.
- **Optional Profile-Addition Guard:** Off by default on fresh installs; toggle on in **Setup** to block creating new Android user profiles/guests to bypass protection, with its own extend-only Time-Lock.
- **Opt-In Settings Tamper Guard:** Off by default on fresh installs; requires typing `CONFIRM` and lets users choose **1h, 24h, 3d, 7d, 30d, or Permanent**, with zero-cooldown ejection and double-Back Settings clearing.
- **8-Item Extend-Only Master Lock & Clock-Tamper Resistance:** Dual wall-clock + monotonic `elapsedRealtime` + `BOOT_COUNT` deadlines with synchronous `.commit()`.
- **Cooldown Overlay Gallery Photo Shuffle:** Pick favorite photos or shuffle your local gallery with smooth 3.5s crossfades behind a dark glass scrim.
- **Anti-Bypass Safe App Whitelist:** Built-in Phone/Emergency Call exemption plus user-picked safe apps where blacklist & browsers always take precedence.
- **Hardware-Backed Privacy:** Fail-closed Android Keystore AES-256-GCM encryption for `.enc` thumbnails and SQLite log reasons, plus optional **Results-Only** and **Metadata-Only** modes.
- **Onboarding & In-App Guide:** 3-Step Quick Setup Wizard, searchable icon-based App Picker, and plain-English **About The Watcher** guide.


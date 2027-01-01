# Security Model & Responsible Disclosure

## Honest Threat Model
The Watcher is designed for **strong personal commitment and impulse friction**—not adversarial enterprise MDM against a hostile device owner with physical PC access:

- **Everyday Phone Use (Protected):**
  - Blocks explicit domains, searches, URLs, UI text, OCR text, and visual nudity locally on-device.
  - Surgically clears offending browser tabs (`about:blank` / tab close) without closing your other safe tabs.
  - Blocks adding new secondary/guest user profiles, casual uninstallation (via Device Admin + Uninstall/Settings Tamper Guard), and weakening any time-locked setting.
- **Known OS-Level Boundaries (Stock Non-Rooted Android):**
  - Without **Device Owner** mode, booting into Android Safe Mode or running `adb uninstall` from a PC can remove any user-installed app.
  - Enrolling optional **Device Owner** mode (`dpm set-device-owner`) closes Safe Mode, Add User, and Uninstall at the OS level, with a user-controlled **Device Owner Release Time-Lock** so users never permanently brick their own phones.

## Reporting Bugs or Bypasses
If you discover a crash, false positive (benign content blocked), false negative (explicit content missed), or tamper-guard bypass, please open a GitHub Issue with:
- Android version & phone model (e.g., Pixel 6 / Android 17, Samsung S24 / Android 15)
- Browser or app name
- Steps to reproduce (please do not attach explicit images)


# Privacy Policy — The Watcher (Android)

The Watcher is built to be **100% local and privacy-first**:

1. **Zero Cloud Processing & Zero Telemetry:**
   - All URL/text checks, **NudeNet `320n.onnx`** visual inference, and **ML Kit Latin OCR** run **entirely on-device**.
   - No screenshots, browsing history, OCR text, or usage analytics are ever sent to any developer server.
2. **Privacy-Safe Snapshot Policy:**
   - `AMBER` and `RED` frames are **never saved as images**—only minimal text metadata (timestamp, category, matched rule) is logged locally in `jev_guard.db`.
   - Optional `GREEN` (safe) visual snapshots are low-resolution thumbnails capped at your chosen limit (`0 / 10 / 20`, auto-purged after 24 hours). Setting the cap to `0` disables saving thumbnails completely.
3. **Optional Layer 0 Local DNS Sinkhole:**
   - Runs locally via Android's `VpnService` on your device (no remote VPN server).
   - Blocked domains are answered locally with `NXDOMAIN`.
   - Allowed DNS queries are forwarded directly to **Cloudflare Family (`1.1.1.3`)**; regular web/video/app traffic does not pass through the VPN.
4. **Strict Self-Exclusion:**
   - The Watcher never captures, OCRs, or logs its own screens.
5. **Local Data Deletion:**
   - All logs and thumbnails live strictly in the app's private storage and can be pruned anytime via **Declutter Now** on the Home tab.


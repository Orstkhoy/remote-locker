# RemoteLocker Hub (v2.2) — Lock, Clipboard & File Drop, Desk Controls, and Live Screen

An all-in-one **Windows PC + Android** companion hub that works out of the box over **both Local Wi-Fi (LAN) and the Internet (mobile data)** — no relay setup required!

- **Lock Tab:** Fullscreen multi-monitor PC lock + keyboard/cursor blocker, biometric phone unlock, and hidden Emergency Recovery PIN (`Ctrl+Shift+Alt+U` or bottom-right corner `Emergency PIN`).
- **Clipboard Tab:** Two-way Phone ↔ PC clipboard sync, **Open Link on PC**, **Clipboard History** (up to 30 snippets), and **two-way Photo & File Drop** (up to 50 MB over Wi-Fi LAN, or ≤2.5 MB over Internet Relay).
- **Desk Tab:** Live auto-refreshing PC telemetry (**CPU %, RAM, Disk, Network speed, Uptime, Battery**), **Media Remote** (Prev / Play-Pause / Next), real Windows **Master Volume slider & Mute**, and **Power Controls + Sleep/Shutdown Countdown Timer** (15m / 30m / 60m).
- **Screen Tab:** Live PC screenshare with **multi-monitor switching**, **Quality/FPS presets** (Fast LAN / Crisp HD / Relay Saver), **1-tap Save HD Screenshot** to phone Gallery (`Pictures/RemoteLocker`), **Fullscreen Landscape mode with pinch-to-zoom**, and **Tap-to-Click / Double-Tap / Long-Press Right-Click / Scroll / Remote Keyboard** control.

---

## Ready-to-Use Deliverables (`dist/`)

- **Windows PC Hub:** `dist/RemoteLockerPC.exe` (standalone native Windows executable, zero dependencies)
- **Android App APK (v2.2):** `dist/RemoteLocker.apk` (install directly over previous versions without losing your paired PC!)
- **Internet Relay Server:** `relay-server/` (zero-dependency Node.js server + Dockerfile)

---

## Quick Start

1. **On Windows:** Run `dist/RemoteLockerPC.exe`.
   - Set a custom **Emergency Recovery PIN** (default initial PIN is `246810`).
   - Click **Allow Port in Windows Firewall** (TCP `9847` & UDP `9848`).
   - Use **Share File -> Phone** to drop any PC file into `Downloads\RemoteLocker Drops` for instant download on your phone.
2. **On Android:** Install `dist/RemoteLocker.apk`.
   - If you already paired v1.0, your PC pairing is preserved automatically!
   - Otherwise tap **Scan PC QR Code** (or paste the Pairing Link).
   - Switch between the **Lock**, **Clipboard**, and **Desk** tabs at the bottom of the app.

---

## Built-in Internet Relay (Zero Setup)

RemoteLocker comes pre-configured with a built-in zero-trust Internet Relay (`https://remotelocker.onrender.com`), so mobile-data / away-from-home connections work automatically as soon as you pair!

*(Optional)* If you prefer to self-host your own private relay, deploy `relay-server/` to Render, Railway, Fly.io, Docker, or any Node 18+ host and replace the URL in **2. Internet Relay** on the PC dashboard (or clear it to use LAN Wi-Fi only).

---

## Rebuilding & Testing

- **Build PC Hub EXE:** `powershell -ExecutionPolicy Bypass -File .\pc-agent\build.ps1`
- **Build Android APK:** `cd android-app && .\gradlew.bat assembleDebug`
- **Run Full v2.0 E2E Test Suite:** `node .\tests\e2e-test.js`

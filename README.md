# 🚀 𝐑𝐎𝐆 𝐌𝐀𝐍𝐀𝐆𝐄𝐑 𝟏.𝟎

An all-in-one Android performance management and root utility application, delivered as a standalone APK with a dual-ABI Zygisk bridge (`rog_manager_zygisk`, `arm64-v8a` & `armeabi-v7a`).

📢 **Join our Telegram Channel:**
https://t.me/+5ApEqK8FfKtjOGY9

## ✨ Key Features
- **Adaptive Performance Modes (`Battery`, `Balance`, `Performance`)** resolved dynamically from live CPU policies, available OPPs, governors, and GPU devfreq (internal keys: `battery`, `balance`, `gaming`). Includes OPP-validated `schedutil` tuning and automatic `iosched/mode` synchronization when writable.
- **Per-App Profiles (`gamed.sh`)** with `Automatic profiles`, `Default app mode`, unified **`Profile toast`** picker (`Off` / `Performance only` / `All modes`, `2.5s`), `Restore mode`, a **Settings Overview** card, and automatic exclusion for launchers and `com.kynos88.rog`.
- **Kernel Settings (`HOME → SYSTEM`)** with **SOUND CONTROL** at the top, followed by read-only **I/O SCHEDULER** (`[active]` bracket format), **MEMORY / VM** (`zRAM state`, `zRAM size` in MiB, and all available `zRAM algorithm` entries with `[active]` marker), **NETWORK / TCP**, **CPU GOVERNOR**, **GPU CONTROL**, **CAF CPU BOOST**, and **KERNEL** cards.
- **FastCharging Engine & Charge Limit** with `STATUS:` live electrical readout, 15s handshake guard, journaled Tier 1/2/3 control with exact ROM/kernel restore on `OFF` / `RESET` / detach, full-charge hardware cutoff, thermal-hold visibility (`BAT`, `PMIC`, `QUIET`), `CCL` readout, and consistent uppercase `Thermal` / `HAL` status (`RUNNING` / `STOPPED` / `UNKNOWN`).
- **Reversible Disable Thermal Control** (QS tile: `RUNNING` / `STOPPED`; `HOLD` stays on `FAST CHARGING`; Thermal HAL remains active).
- **Battery Monitor, Notification & Session History**:
  - Flush system-aligned notification layout (`DecoratedCustomViewStyle`, `0dp` horizontal padding) displaying live current (`mA`) and charging power (`W`) in both collapsed and expanded views alongside whole-degree `CPU` / `GPU` temperatures.
  - **Battery Session History** (`HOME → BATTERY → STATS & OPTIONS → SESSION HISTORY`) with dedicated **`CHARGING`** and **`DISCHARGING`** tabs using unified per-session `elapsedRealtime` / `uptimeMillis` clocks, micro-session filtering, `Est. capacity`, `Peak temp` (whole degrees Celsius), `Charger type`, `Peak power`, **30 completed sessions retained per tab (FIFO)**, and separate **`Reset Charging`** / **`Reset Discharging`** actions.
- **FPS Recorder & PerfMon Floating Window** (Detail, Mini, and Hide modes) with live FPS readout, shared one-second whole-degree thermal snapshot, `STD DEV` statistics, and silent `IMPORTANCE_MIN` channels.
- **App Freezer, Net Switcher & Device Faker** (via dual-ABI `rog_manager_zygisk`, `32`/`64`-bit), **CPU Frequency Statistics** (with `Deep sleep`), **Debug Report** ZIP export, and **Liquid Glass UI**.

## ⚙️ Requirements
- A rooted Android device (**KernelSU / KernelSU Next**, **Magisk**, or **APatch**)
- An active **Zygisk** implementation for **Device Faker** (**Zygisk Next** recommended: https://t.me/zygisk_next_ci)

## 📋 Initial Setup
1. Install `ROGMANAGER v-1.0.apk` from [Releases](https://github.com/sipit265-arch/ROG-MANAGER/releases/tag/v1.0-v25.114) (or build from source using `bash build-termux.sh`).
2. Open the application and grant root access plus required permissions (**Notifications** and **Display over other apps** for PerfMon and FPS HUD).
3. Go to **SETTINGS** → **ROOT & MODULE**.
4. Tap **ENABLE STANDALONE ENGINE**, wait until ready, and reboot if prompted.
5. Configure your preferred theme, performance mode, or per-app profiles.

## 📦 Release Identity

| Item | Canonical value |
|---|---|
| Release | `ROG MANAGER 1.0` |
| APK package | `com.kynos88.rog` |
| APK versionName / versionCode | `ROG MANAGER 1.0` / `5` |
| Engine module ID | `rog_manager_engine` |
| Engine version / versionCode | `ROG MANAGER Release 1.0` / `1` |
| Installer/runtime payload | `018` (`install-root.sh`, `RootEngineInstaller.kt`) |
| Zygisk bridge module ID | `rog_manager_zygisk` (`arm64-v8a` & `armeabi-v7a`) |
| Release signer SHA-256 | `2a03157fd24ec94010a16aa18feab23a9dfb042e7ba338a14d2f4617fc803cea` |

See [`CHANGELOG.md`](CHANGELOG.md) for the release notes.

## 🛠️ Build & Pre-Build Tests (Termux)
Run `bash build-termux.sh`. The release runner executes pre-build contract tests, verifies the canonical release key in `/storage/emulated/0/Download/ROG-MANAGER-RELEASE-KEY/`, refuses to start Gradle if the certificate does not match the pinned signer, outputs live build logs, and saves a report under `$HOME/ROG-RELEASE-LOGS/`.

## ⚠️ Notes
- ROG MANAGER identifies tuning capabilities directly from live sysfs CPU/GPU controls rather than relying on `uname -r`.
- Reference device context: POCO X3 Pro (`vayu`), Android 16, KernelSU Next.
- When reporting an issue, attach a **Debug Report** from **SETTINGS**.

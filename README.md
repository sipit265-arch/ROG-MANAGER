# 🚀 𝐑𝐎𝐆 𝐌𝐀𝐍𝐀𝐆𝐄𝐑 𝟏.𝟎

An all-in-one performance management and root utility application, delivered as a standalone APK with a unified Zygisk bridge (`rog_manager_zygisk`).

📢 **Join our Telegram Channel:**
https://t.me/+5ApEqK8FfKtjOGY9

## ✨ Key Features
- **Adaptive Performance Modes (`Battery`, `Balance`, `Performance`)** resolved dynamically from live CPU policies, available OPPs, governors, and GPU devfreq (internal keys remain `battery`, `balance`, `gaming`).
- **Per-App Profiles (`gamed.sh`)** with `Automatic profiles`, `Default app mode`, `Mode change toast` (`2.5s`), **Restore toast for all modes** (`TOAST_ALL`), `Restore mode`, a **Settings Overview** card, and automatic exclusion for launchers and `com.kynos88.rog`.
- **Kernel Settings (Direct from `HOME → SYSTEM`)** with **SOUND CONTROL** (and its configuration button) at the top, followed by read-only **I/O SCHEDULER**, **MEMORY / VM**, **CPU GOVERNOR**, **GPU CONTROL**, **CAF CPU BOOST**, and **KERNEL** cards.
- **FastCharging Engine & Charge Limit** with thermal-hold visibility (`BAT`, `PMIC`, `QUIET`), `CCL` readout, charge-limit hold detection, and a dynamic stopped-daemon line when Disable Thermal is ON.
- **Reversible Disable Thermal Control** (QS tile: `RUNNING` / `STOPPED`; `HOLD` stays on `FAST CHARGING`; Thermal HAL stays running).
- **Battery Monitor & Notification** with FKM-style battery usage percentages (`Screen on` / `Screen off`), deep sleep/awake split, anti-spike guards on sticky battery broadcasts, and CPU/GPU whole-degree temperature rows.
- **FPS Recorder & PerfMon Floating Window** (Detail, Mini, and Hide modes) using a shared one-second thermal snapshot, silent `IMPORTANCE_MIN` channels while active, and automatic notification dismissal when hidden/idle.
- **App Freezer, Device Faker & CPU/GPU Spoofer** via `rog_manager_zygisk`, **CPU Frequency Statistics** (with `Deep sleep`), **Debug Report** ZIP export, and **Liquid Glass UI** with a sticky front-page **HOME** banner only.

## ⚙️ Requirements
- A rooted Android device (**KernelSU/Fork**, **Magisk**, or **APatch**)
- An active **Zygisk** implementation for Device Faker and CPU/GPU Spoofer (**Zygisk Next** recommended: https://t.me/zygisk_next_ci)

## 📋 Initial Setup
1. Install `ROGMANAGER v-1.0.apk` (built from this source with `bash build-termux.sh`).
2. Open the application and grant root access plus required permissions (**Notifications** and **Display over other apps** for PerfMon and FPS HUD).
3. Go to **SETTINGS** → **ROOT & MODULE**.
4. Tap **ENABLE STANDALONE ENGINE**, wait until ready, and reboot if prompted. (Engine payload version `012` automatically refreshes scripts on upgrade, preserves app-owned configuration, and retains only the latest backup snapshot in `/data/adb/rog_manager-backups/`.)
5. Configure your preferred theme, performance mode, or per-app profiles.

## 📦 Current Release Identity — V25.99

| Item | Canonical value |
|---|---|
| Source revision | `V25.99` (Fixed stuck `Checking internal Root Engine…` cache-bypass bug in `refreshRootSnapshot()`, added `LeadingMarginSpan` hanging indent so wrapped values stay under the right column on all cards incl. `HOME → CPU`/`BATTERY`, shortened `Hardware Max (info)` → `Hardware Max`, aligned `Standalone Engine Active` dialog; Engine payload stays `012`) |
| APK package | `com.kynos88.rog` |
| APK versionName / versionCode | `ROG MANAGER 1.0` / `5` |
| Engine module ID | `rog_manager_engine` |
| Engine version / versionCode | `ROG MANAGER Beta 1.0` / `1` |
| Installer/runtime payload | `018` (`install-root.sh`, `RootEngineInstaller.kt`) |
| Zygisk bridge module ID | `rog_manager_zygisk` |
| Release signer SHA-256 | `2a03157fd24ec94010a16aa18feab23a9dfb042e7ba338a14d2f4617fc803cea` |
| Legacy signer SHA-256 (historical APKs) | `088927c763447ebbbefd7b86690db0a74850cfa1f24a43e22d1dd3a3e2b2f67b` |

See [`CHANGELOG.md`](CHANGELOG.md) for the complete consolidated change history. Android Gradle build, final APK signer verification, and device runtime validation are **NOT TESTED** until performed in Termux on the target device.

## 🛠️ Build & Pre-Build Tests (Termux)
Run `bash build-termux.sh`. The release runner runs contract tests, verifies the canonical release key in `/storage/emulated/0/Download/ROG-MANAGER-RELEASE-KEY/`, refuses to start Gradle if the certificate does not match the pinned signer, outputs live build logs, and saves a report under `$HOME/ROG-RELEASE-LOGS/`.

## ⚠️ Notes
- RE404 reports a UID-dependent fake `uname` release in its `newuname` syscall path. ROG MANAGER identifies tuning capabilities from live sysfs CPU/GPU controls, not `uname -r`.
- Reference device context: POCO X3 Pro (`vayu`), Android 16 / InfinityX 3.12, KernelSU/KernelSU Next.
- When reporting an issue, attach a **Debug Report** from **SETTINGS**.

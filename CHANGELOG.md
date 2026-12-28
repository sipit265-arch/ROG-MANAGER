# ROG MANAGER — Changelog

## ROG MANAGER 1.0 — Initial Release

First public standalone release of **ROG MANAGER** (`com.kynos88.rog`, `versionName=ROG MANAGER 1.0`, `versionCode=5`, Engine module `rog_manager_engine` `versionCode=1`, payload `018`).

### Core Architecture & Signing
- Standalone APK architecture with embedded root engine (`rog_manager_engine`) and automatic backup/restore management during engine attach and detach (`RESTORE & DETACH ENGINE`).
- Release signing pinned strictly to the canonical Download keystore (`/storage/emulated/0/Download/ROG-MANAGER-RELEASE-KEY/rog-manager-release.p12`, SHA-256 `2a03157fd24ec94010a16aa18feab23a9dfb042e7ba338a14d2f4617fc803cea`) with preflight certificate verification.
- Unified **Liquid Glass UI** with formal English interface labels, consistent 3-column colon alignment, hanging indent wrapping, and ` • ` bullet separators across cards and dialogs.

### Performance Engine & Per-App Profiles
- **Dynamic Adaptive Modes** (`Battery`, `Balance`, `Performance`) resolved from live CPU policies, available OPPs, governors, and GPU devfreq (`battery`, `balance`, `gaming`).
- Per-mode, per-cluster `schedutil` tuning (`hispeed_load`, OPP-validated `hispeed_freq`, and rate limits) plus automatic `/sys/block/sd?/queue/iosched/mode` sync when writable.
- Atomic GPU governor switching with transient `EINVAL` settle handling.
- **Per-App Profiles (`gamed.sh`)** featuring automatic foreground detection, launcher and self-package exclusion, `Default app mode`, `Restore mode`, a **Settings Overview** card, and a unified 3-option **`Profile toast`** picker (`Off` / `Performance only` / `All modes`, `2.5s`).
- Low-overhead background daemon (`screen_on` built-in read, idle sleep when screen is off, and cached QS state publishing).

### Kernel Settings (`HOME → SYSTEM`)
- **SOUND CONTROL** card at the top with direct configuration access.
- Read-only **I/O SCHEDULER** (`SDA`–`SDF` with `[active]` scheduler and mode), **MEMORY / VM** (`zRAM state`, 64-bit `zRAM size` in MiB, all available `zRAM algorithm` entries with `[active]` notation, and `swappiness`), and **NETWORK / TCP** (`available` and active algorithm).
- Per-cluster **CPU GOVERNOR** (`LITTLE`, `BIG`, `PRIME`), **GPU CONTROL**, and **CAF CPU BOOST** showing kernel-provided governors, MHz frequencies, and boost duration in `ms`.
- Compact `release` and build version on `HOME → SYSTEM`, with full `/proc/version` inside **Kernel Settings → KERNEL**.

### FastCharging Engine, Charge Limit & Thermal Control
- **Journaled FastCharging Engine (`fc/backend.sh`)** implementing Tier 1 flags, Tier 2 current limits, and Tier 3 thermal nodes with full value and permission backup (`own_take`) and exact ROM/kernel restore on `OFF`, `RESET`, unplug, Charge Limit hold, full-charge cutoff, `THERMAL_HOLD`, or engine detach.
- 15-second post-plug handshake window for fast-charging negotiation and full-charge hardware cutoff (`100%` hold, release on unplug or `<= 98%`).
- Unified `STATUS:` and `Telemetry` rows with thermal-hold visibility (`BAT`, `PMIC`, `QUIET`, `CCL`), synchronized QS tile state, and consistent uppercase `Thermal` / `HAL` status (`RUNNING` / `STOPPED` / `UNKNOWN`).
- Reversible **Disable Thermal** control with quick-settings tile support while keeping the Thermal HAL active.

### Battery Monitor, Notification & Session History
- Flush system-aligned custom notification (`DecoratedCustomViewStyle`, `0dp` horizontal padding) displaying live current (`mA`), charging power (`W`) while charging, whole-degree `CPU` / `GPU` temperatures, and `Fully charged` state when full and plugged in.
- **Battery Session History** (`HOME → BATTERY → STATS & OPTIONS → SESSION HISTORY`) with dedicated **`CHARGING`** and **`DISCHARGING`** tabs, unified per-session `elapsedRealtime` / `uptimeMillis` clocks, micro-session filtering (`>= 60s` or `>= 1%` change), `Est. capacity`, whole-degree `Peak temp`, `Charger type`, `Peak power`, Screen-On/Off breakdown, **30 completed sessions retained per tab (FIFO)**, and separate **`Reset Charging`** / **`Reset Discharging`** actions.

### Telemetry, Utilities & Zygisk Bridge
- **Dual-ABI Zygisk Bridge (`rog_manager_zygisk`)** bundling both `arm64-v8a` and `armeabi-v7a` libraries for **Device Faker**.
- **FPS Recorder & PerfMon Floating Window** (Detail, Mini, and Hide modes) with live FPS tracking, shared one-second whole-degree thermal snapshot, `STD DEV` reporting, split `Batt` / `CPU` peak temperature summaries, and silent `IMPORTANCE_MIN` channels that dismiss automatically when inactive.
- **App Freezer** and **Net Switcher** with persistent stale-while-revalidate app caching and asynchronous lazy icon loading.
- **CPU Frequency Statistics** (with `Deep sleep`), **Debug Report** ZIP export, and direct icon-only Telegram link (`https://t.me/+5ApEqK8FfKtjOGY9`).

### Battery Monitor Notification — Percentage Reference
Exact formulas and data sources from `BatteryMonitorService.kt` and `BatteryMonitorMetrics.kt` (`battery_events_v2`):
- **Top battery level (`XX%`)**: Current battery level from Android's sticky `ACTION_BATTERY_CHANGED` broadcast (`level`, `1..100`).
- **`Active: X.XX%/h`**: Screen-on discharge rate while unplugged — `battery_lost_during_screen_on / (screen_on_duration / 3_600_000.0)` (computed once `screen_on_duration >= 60s`).
- **`Idle: X.XX%/h`**: Screen-off discharge rate while unplugged — `battery_lost_during_screen_off / (screen_off_duration / 3_600_000.0)` (computed once `screen_off_duration >= 60s`).
- **`Screen on: ... (X%)`**: Total battery percentage dropped during screen-on time while unplugged (`lostOnPercent%`).
- **`Screen off: ... (X%)`**: Total battery percentage dropped during screen-off time while unplugged (`lostOffPercent%`).
- **`Deep sleep: ... (XX.XX%)`**: Share of screen-off time where the CPU was suspended (`deep_sleep_millis * 100 / screen_off_duration`).
- **`Awake: ... (XX.XX%)`**: Share of screen-off time where the CPU stayed awake (`idle_awake_millis * 100 / screen_off_duration`).

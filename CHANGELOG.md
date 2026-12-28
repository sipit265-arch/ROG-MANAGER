# ROG MANAGER — Changelog

Single consolidated changelog for **ROG MANAGER Standalone** (`com.kynos88.rog`, `versionName=ROG MANAGER 1.0`, `versionCode=5`, Engine payload `012`).

## V25.114 (Engine payload 018)
- Fixed duplicate local declaration `val voltageMv` in `BatteryMonitorService.kt:574` by renaming the session-sampling variable to `sessionVoltageMv`.

## V25.113 (Engine payload 018)
- Fixed `collapsedSummary` in `BatteryMonitorService.kt` so the collapsed notification keeps both live current (`mA`) and charging power (`W`) (e.g. `61% · 37°C · Charging ⚡️ · 2492 mA · 8.3 W`).
- Retains flush notification padding (`0dp` horizontal padding on `DecoratedCustomViewStyle`) and all `V25.112`/`V25.111`/`V25.110` fixes.

## V25.112 (Engine payload 018)
- Removed redundant horizontal padding from `notification_battery_collapsed.xml` (`12dp` -> `0dp`) and `notification_battery_expanded.xml` (`16dp` -> `0dp`) because `Notification.DecoratedCustomViewStyle()` already applies standard system notification insets, aligning ROG MANAGER notification content flush with other apps.
- Preserved live charging wattage (`W`) in the collapsed notification top line (e.g. `57% · 36°C · Charging ⚡️ · 8.3 W`).

## V25.111 (Engine payload 018)
- Fixed `V25.110` Gradle Kotlin compile errors: added missing `import kotlin.math.roundToLong` in `BatterySessionEngine.kt` and replaced invalid `sensors?.voltageMv` with `sensors?.voltageNowUv?.div(1000L)?.toInt()` in `BatteryMonitorService.kt`.
- Standardized `HAL` status casing to uppercase (`RUNNING` / `STOPPED` / `UNKNOWN`) in both the `FAST CHARGING ENGINE` and `DISABLE THERMAL` cards on the `CHARGER` tab so it matches `Thermal: RUNNING`.

## V25.110 (Engine payload 018)
- Fixed `SYSTEM` card `Kernel:` colon alignment in `MainActivity.kt` by matching multiline values with `kvMultiLineRegex` (`RegexOption.DOT_MATCHES_ALL`) inside `fillRogRows`.
- Updated `KernelSettingsReader.kt` so `MEMORY / VM` displays all available `zRAM algorithm` entries with `[active]` bracket notation (matching `SDA scheduler` and `SDA mode`).
- Renamed `NOW:` label to `STATUS:` in the `FAST CHARGING ENGINE` card on the `CHARGER` tab (`Telemetry` retained).
- Rebuilt `BatterySessionEngine.kt` with unified per-session `elapsedRealtime`/`uptimeMillis` clocks (fixes `Screen-Off > Duration` and anomalous `Idle drain` spikes) and a micro-session filter (`>= 60s` or `>= 1%` change).
- Added independent `Charging` session recording (`Est. capacity`, `Peak temp` in whole degrees Celsius, `Charger type`, `Peak power`, plus Screen-On/Screen-Off breakdown).
- Upgraded `Battery Session History` dialog with `CHARGING` and `DISCHARGING` tabs (30 completed sessions retained per tab, FIFO) and tab-scoped `Reset Charging` / `Reset Discharging` actions in formal English.

## V25.109 (Engine payload 018)
- Fixed Kotlin compile error in `MainActivity.kt:3603–3604`: replaced literal newline inside `joinToString("\n")` with escaped `\n` (which had caused cascading parse errors including false `welcomeSlideMemory` unresolved references in Termux `V25.107`).
- Retained all `V25.108` fixes (live FPS reading inside ROG MANAGER without recording in `fps_daemon.sh`, dual-ABI Zygisk Bridge `0357858`, cleaned naming, isolated fake-sysfs contract tests).

## V25.108 (Engine payload 018)
- **Live FPS visible without recording (`app/src/main/assets/fps/fps_daemon.sh`)**: allowed `target="auto"` to track the current foreground app including `com.kynos88.rog` (only `com.android.systemui` and empty values are ignored). Previously, opening either the **FPS Monitor** bubble (`START`) or **PerfMon Floating Window** (`ROG_HUD`) while inside ROG MANAGER returned `bg`, causing `--` / `-- FPS WAIT` until switching apps or starting `REC`. Recording target selection (`FpsSession.focusedPackage`) and auto-overlay package matching remain unchanged.

## V25.107 (Engine payload 018)
- **Fixed `tests/ui/thermal-perfmon-display-contract.sh` assertion**: updated expected label `'Default ROM/kernel :'` to `'Default ROM/kernel:'` to match `MainActivity.kt` `setIfChanged()` aligned colon formatting introduced in `V25.101`.

## V25.106 (Engine payload 018)
- **Termux pre-build test isolation (`tests/fc/run-fastcharge-tests.sh`)**: isolated `/sys/class/thermal`, `/sys/module/msm_thermal`, `/sys/kernel/msm_thermal`, and `/sys/kernel/fast_charge` inside the fake sysfs harness so on-device Termux builds never touch live kernel nodes (`journaled_nodes_tracked` `4/4` instead of `5`).
- **Identity cleanup (`fc/backend.sh`, `CHANGELOG.md`)**: replaced remaining third-party wording in comments/changelog with `ROG Manager FastCharging`.

## V25.105 (Engine payload 018)
- **Dual 32-bit + 64-bit Unified Zygisk Bridge (`rog_manager_zygisk`)**:
  - Added `app/src/main/assets/payload/rog/zygisk/armeabi-v7a.so` (SHA-256 `c54768f87314c495409837f28ebc0b4ed3e332204a6895395071cce412e219e9`) and updated `arm64-v8a.so` (SHA-256 `d2ec6afc23a4bdee4bf550e952b458ec09dbc3eb3dcda913f548ff600ac8180c`) from `rog-cpu-gpu-zygisk` commit `0357858` (both include `sd8e_ex_g6` / `Apple A20 Pro` presets and the `dev_t` 32-bit cast fix).
  - Updated `install-root.sh`, `rog/customize.sh`, and `rog/spoof.sh` to copy, `chmod 0644`, and compare both `arm64-v8a.so` and `armeabi-v7a.so`, triggering `reboot_required=1` when either ABI library is added or updated.
  - Preserved all `V25.104` FastCharging / Charge Limit / `RESTORE & DETACH ENGINE` fixes and `FC_PAYLOAD_VERSION=42`.

## V25.104 (Engine payload 017)
- **Fixed `tests/fc/run-fastcharge-tests.sh` pre-build gate failure (`fc/backend.sh`, `tests/fc/run-fastcharge-tests.sh`)**:
  - Updated `plug_ts` 15s handshake guard so already-owned nodes (`-s "$J_CAP"`) and explicit immediate re-asserts never get blocked in `waiting_handshake`, while fresh plug-ins still honor the 15s Xiaomi Mi Turbo / PD handshake window (`FC_HANDSHAKE_SEC=15`).
  - Updated `tests/fc/run-fastcharge-tests.sh` to verify the approved journaled Tier 2 `usb/current_max` boost (`2500000` → `6000000`) and exact ROM/kernel restore back to `2500000` on OFF/RESET.

## V25.103 (Engine payload 016)
- **`RESTORE & DETACH ENGINE` completeness (`rollback-root.sh`, `fc/backend.sh`)**: added `fc_therm.journal` (`$J_THERM_FC`) verification to `shutdown_restore`, `cleanup_runtime`, and `rollback-root.sh` so detach refuses to proceed unless every FastCharging Tier 1/2/3, Charge Limit, Full cutoff, thermal, and CCL node is verifiably restored to its exact ROM/kernel default. Cleaned `plug_ts` during runtime cleanup.

## V25.102 (Engine payload 015)
- **Full journaled ROG Manager FastCharging Tier 1 + Tier 2 + Tier 3 (`fc/backend.sh`)**: applied **only** when FastCharging toggle is **ON**, charger is **plugged in**, after the 15s Mi Turbo/PD handshake, and while Charge Limit (`limit`), Full-charge cutoff (`full`), and `THERMAL_HOLD` are **not** active.
  - **Tier 1** (`fastcharge_mode`, `fastcharge`, `usb/fast_charge`, `battery/fast_charge`, `fastchg_enabled`, `allow_hvdcp3`) journaled in `fc_flags.journal` (`own_take "$J_FLAGS"`).
  - **Tier 2** (`battery/input_current_limit`, `ac/current_max`, `usb/current_max`, `battery/input_current_max`, `usb/input_current_settled`, `wireless/current_max`, `usb/hw_current_max`) journaled in `J_CAP` (`own_take "$J_CAP"`, **never** hardcoded `3000000` on OFF).
  - **Tier 3** (`msm_thermal/enabled`, `thermal_zone0/mode`, `input_suspend_temp`, `temp_warm`, `jeita_temp_above_t4_cv`) journaled in dedicated `fc_therm.journal` (`own_take "$J_THERM_FC"`, **never** `chmod 777` without backup) and automatically restored to exact original ROM/kernel values and permissions on **OFF / RESET / unplug / Charge Limit / Full cutoff / `THERMAL_HOLD`**.

## V25.101 (Engine payload 014)
- **FastCharging card & Engine label sync (`MainActivity.kt`, `fc/backend.sh`)**: routed `FastCharging` card status (`fcStatus["cur"]`) through `setIfChanged()` so `Status` and `Telemetry` colons align vertically with `•` bullets matching `FAST CHARGING ENGINE`, `Charge Limit`, and `Disable Thermal`. Exposed `ult_reason` from `fc/backend.sh` so both cards show identical labels (`STANDBY • Waiting for charger`, `STANDBY • Waiting for handshake`, `HOLD • Battery full (cutoff active)`, `HOLD • Charge limit <stop>%`, `ACTIVE`, `THERMAL HOLD`, `OFF • Default ROM/kernel`).
- **Safety audit verified (`fc/backend.sh`)**: confirmed zero hardcoded `3000000`, zero `chmod 777`, zero `thermal_zone0/mode` disable, and zero `jeita_temp_above_t4_cv` overrides; all Tier 1 writes remain journaled via `own_take "$J_FLAGS"` with exact original value/permission restore on OFF/RESET/unplug.

## V25.100 (Engine payload 013)
- **Safe FastCharging Tier 1 + handshake (`fc/backend.sh`)**: waits up to 15s after plug-in for Xiaomi Mi Turbo / PD handshake, applies journaled Tier 1 fastcharge flags via `own_take` (exact original value and permission restored on OFF/RESET), never writes hardcoded `3000000` or disables JEITA/`thermal_zone0`, and automatically stands by when Charge Limit or Full-charge cutoff holds.
- **Full-charge hardware cutoff (`fc/backend.sh`)**: added `full` reason to the existing Charge Limit coordinator (`input_suspend=1`, fallback `battery_charging_enabled=0`, verified via `hold_verify`) when plugged in at `100%` / `Full`, releasing on unplug or `<= 98%`. Regenerated `fc/integrity.sha256` and bumped Engine payload `012` → `013` (`FC_PAYLOAD_VERSION` remains `42`).
- **`BatteryMonitorService` notification**: displays `100% • <temp>°C • Fully charged` when full and plugged in (matching FKM), hides `Charging ⚡` / power metrics while full, and tightens the `Active / Idle` line.
- **QS Tile sync (`MainActivity.kt`)**: tracks combined `cur_state|fc_boost_state` so `FastChargingTileService` refreshes on `ON`/`STANDBY`/`HOLD`/`OFF` transitions.
- **`HOME` cards colon alignment (`MainActivity.kt`)**: measures KV labels using each built row's actual `Paint` with `dp(16)` padding so every `:` lines up cleanly across `CPU`, `BATTERY`, and `SYSTEM`.
- **Kernel display swap (`MainActivity.kt`, `KernelSettingsReader.kt`)**: `HOME → SYSTEM` shows compact `release` & `#...` build version; `Kernel Settings → KERNEL` shows full `/proc/version`.
- **Telegram link (`MainActivity.kt`)**: icon-only button opening `https://t.me/+5ApEqK8FfKtjOGY9` directly (visible `"Telegram @Kynos88"` label removed; author markers and `NOTICE.txt` preserved).

## V25.99 (Root Status Cache Fix, Hanging Indent Alignment & Standalone Dialog Polish)
- **Fixed stuck `Checking internal Root Engine…` (`MainActivity.kt`)**: Routed progress labels in `refreshRootSnapshot(true)` through `setIfChanged()` so `alignedKvRawCache` is never left stale with the previous result when refreshing root/module status.
- **Hanging indent for wrapped values (`MainActivity.kt`)**: Added `LeadingMarginSpan.Standard(0, valueStop)` to both `formatAlignedKv()` and `fillRogRows()` so wrapped multi-line values (e.g. `Hardware Max`, `Thermal`, `SYSTEM Kernel`) stay aligned under the right value column instead of bleeding under the label.
- **`HOME → CPU` card (`MainActivity.kt`)**: Shortened `Hardware Max (info)` to `Hardware Max` with ` • ` separators.
- **`Standalone Engine Active` dialog (`MainActivity.kt`)**: Formatted popup status lines with `formatAlignedKv()` so all 6 colons align vertically.
- Engine payload remains `012` (no root script changes).

## V25.98 (Complete `:` Alignment Sweep — Root Status, Charge Limit, Thermal & Battery History)
- **Widened `kvLineRegex` (`MainActivity.kt`)**: Raised label limit from 26 to 36 characters (so long labels like `Internal Fast Charging backend` align cleanly) and added optional `forcedLabelStop` parameter to `formatAlignedKv()` / `setIfChanged()`.
- **`SETTINGS → ROOT ENGINE STATUS` (`MainActivity.kt`)**: Shared one measured colon stop across `rootStatus` and `moduleStatus` so `Internal Root Engine`, `Internal ROG backend`, and `Internal Fast Charging backend` align vertically, with ` • ` bullet separators.
- **`CHARGER → Charge Limit` & `DISABLE THERMAL` (`MainActivity.kt`)**: Routed `fcStatus["climit"]` and thermal `statusView` through `setIfChanged()` with ` • ` separators.
- **`Battery Session History` (`MainActivity.kt`)**: Split combined `Consumption: ... | Screen-On: ...` lines into separate rows and applied 3-column `:` alignment to every session card.
- Engine payload remains `012` (no root script changes).

## V25.97 (GPU Governor EINVAL Fix, PerfMon Notification Dismiss & Global `:` Alignment)
- **GPU governor transition fix (`preset.sh`)**: Switched `write_gpu_governor_wait()` to atomic `echo` with a single `0.3s` settle retry on transient `EINVAL` during CPU/mode transitions, and allowed `gpu_attach_governor()` to try both `performance` and `simple_ondemand` stepping paths cleanly (fixes `powersave → msm-adreno-tz` rollback on Anymore ROG `4.14.357`).
- **PerfMon notification visibility (`PerfMonService.kt`)**: Dismisses the silent `ROG Manager PerfMon` notification (`STOP_FOREGROUND_REMOVE` + `cancel(8704)`) immediately after satisfying Android's `startForeground()` contract when in `Automatic` mode with no game in foreground, re-attaching it when the HUD is displayed.
- **Global 3-column `Label | : | Value` alignment & ` • ` bullets (`MainActivity.kt`)**: Added reusable `TabStopSpan`-based alignment inside `setIfChanged()` and `fillRogRows()` across `HOME` cards (`CPU`, `GPU`, `BATTERY`, `SYSTEM`), detail pages (`CPU`, `GPU`, `Memory`, `Battery Monitor`, `System`), **`FAST CHARGING ENGINE`** (`HAL` split to its own row, `Charge Limit : ON • stop% • resume%`), and **`ACTIVE PERFORMANCE PROFILE`** (`CPU LITTLE`/`BIG`/`PRIME`, `GPU`, `Temperature`, removed `GPU governor remains dynamic.`).
- Bumped Engine payload version from `011` to `012`.

## V25.96 (Kernel Settings Per-Cluster Layout, zRAM 0 MiB Fix, CAF CPU Boost & Bullet Separators)
- **zRAM `0 MiB` overflow fix (`KernelSettingsReader.kt`)**: Emits raw `zRAM bytes` from shell and converts to `MiB` in Kotlin (`Long` 64-bit) to prevent Android 32-bit `mksh` arithmetic overflow when `disksize` is `4294967296` (4 GiB → now correctly shows `4096 MiB`).
- **CPU GOVERNOR per-cluster (`KernelSettingsReader.kt`, `MainActivity.kt`)**: Replaced `policy0`/`policy4`/`policy7` with accent cluster sub-headers (`● LITTLE CLUSTER`, `● BIG CLUSTER`, `● PRIME CLUSTER`) and shortened `governors`/`frequencies` labels to `governor`/`frequency` (also applied to GPU CONTROL).
- **CAF CPU BOOST per-cluster (`KernelSettingsReader.kt`)**: Parsed raw `input_boost_freq` pairs (`0:0 1:0 ... 7:0`) into FKM-style read-only cluster rows (`LITTLE`, `BIG`, `PRIME` in MHz via `kHz / 1000`), `duration` (`ms`), and `sched_boost` (`Disabled`/`Enabled`).
- **Bullet separators (`KernelSettingsReader.kt`)**: Formatted all multi-value lists (`scheduler`, `mode`, `available` TCP, CPU/GPU `governor`, CPU/GPU `frequency`) with consistent ` • ` separators.
- Engine payload remains `011` (no root script changes).

## V25.95 (Dynamic `schedutil` `hispeed_freq` & `hispeed_load` Per Mode)
- Extended `apply_cpu()` in `preset.sh` to dynamically tune `schedutil/hispeed_load` and OPP-validated `schedutil/hispeed_freq` (clamped within `[min, max]`) per mode and per cluster:
  - **Battery**: `hispeed_load=95`, `hispeed_freq` at `TIER:25` (below `TIER:40` ceiling; e.g., ~`672` / `1114` / `1306 MHz` on Anymore ROG `4.14.357`).
  - **Balance**: `hispeed_load=90`, `hispeed_freq` at `TIER:60`.
  - **Performance** (when `schedutil` is used): `hispeed_load=85`, `hispeed_freq` at `TIER:80`.
- Bumped Engine payload version from `010` to `011`.

## V25.94 (PerfMon Crash Fix, Persistent Icon Fallback, Kernel Settings zRAM/TCP/I/O Mode & Anymore ROG Tuning)
- **PerfMon crash fix (`PerfMonService.kt`)**: Fixed `ForegroundServiceDidNotStartInTimeException` on resume after exiting a game and closing the FPS bubble by calling `startForeground()` at the top of `onStartCommand()` and removing the premature `stopForeground()` call in `onCreate()`.
- **Hidden app icons (`AppListCache.kt`, `MainActivity.kt`, `AppFreezeActivity.kt`)**: Re-enabled `allowRootFallback = true` inside asynchronous lazy-load icon workers only (keeping list open instant) and persisted resolved APK paths in `SharedPreferences` (`rog_apk_path_cache`) so `su -c "pm path"` runs only once per package.
- **Kernel Settings cleanup (`KernelSettingsReader.kt`)**:
  - **I/O SCHEDULER**: Kept `scheduler` and added `/sys/block/sd?/queue/iosched/mode` (when readable); removed static `read_ahead_kb` and `nr_requests`.
  - **MEMORY / VM**: Added **zRAM** group (`zRAM state`, `zRAM size`, `zRAM algorithm` active value) above `swappiness`; removed static `vfs_cache_pressure`, `dirty_ratio`, `dirty_background_ratio`, and `min_free_kbytes`.
  - **NETWORK / TCP**: Added new card showing `available` and uppercase `active` TCP congestion control algorithm (e.g., `WESTWOOD`).
- **Anymore ROG mode tuning (`preset.sh`)**: Automatically syncs `/sys/block/sd?/queue/iosched/mode` (`powersave` / `balance` / `gaming`) when writable, and softens `schedutil` rate limits in **Battery** mode (`up_rate_limit_us=2000`, `down_rate_limit_us=5000`, `pl=0`) so LITTLE/BIG drop cleanly to `300 / 710 MHz` when idle.
- Bumped Engine payload version from `009` to `010`.

## V25.93 (Profile Toast Picker, Instant App Cache, Charging-Only Watt & Aligned Kernel Settings)
- **App Profile Settings (`Profile toast`)**: Replaced the two separate toast toggles (`Mode change toast` + `Restore toast for all modes`) with one unified 3-option Liquid Glass picker **`Profile toast`** (`Off` / `Performance only` / `All modes`), persisted as `TOAST_MODE=off|perf|all` in `app_profiles` while syncing legacy `TOAST` and `TOAST_ALL` (`backend.sh`, `gamed.sh`, `MainActivity.kt`). Updated the **Settings Overview** card.
- **Instant app list cache & lazy icons (`NET SWITCHER`, `APP FREEZER`)**: Removed the 5-minute TTL discard in `AppListCache.kt` (persistent stale-while-revalidate disk cache), disabled per-app `su -c "pm path"` icon fallback during bulk/scroll loading (`allowRootFallback = false`), and switched both screens to render app names/statuses first while lazy-loading icons asynchronously (`MainActivity.kt`, `AppFreezeActivity.kt`).
- **Battery Monitor notification (`BatteryMonitorService.kt`)**: Displayed Watt (`W`) **only while charging** (and Charge Limit inactive); discharging now shows `mA` only in both collapsed and expanded states.
- **Kernel Settings alignment (`KernelSettingsReader.kt`, `MainActivity.kt`)**: Rendered all Kernel Settings cards as a 3-column aligned table (`Label` | `:` | `Value`) so colons line up vertically and long values wrap cleanly in the right column; uppercased `SDA`–`SDF` and added group spacing between `SD*` devices in **I/O SCHEDULER** and between `policy*` blocks in **CPU GOVERNOR** (with concise `policyX governors` / `policyX frequencies` labels).
- Bumped Engine payload version from `008` to `009`.

## V25.92 (Faster Mode Switching & Lower Daemon Overhead)
- **`mode.sh`**: Skips re-running `tuning.sh snapshot` when `$DATA/tuning/kernel-defaults.conf` already matches the current `boot_id`, and reuses the `GPU|...` path returned by `preset.sh apply` inside `refresh_mode_info()` instead of spawning `preset.sh detect` a second time.
- **`gamed.sh`**: Caches `_QS_LAST_STATE` in memory inside `publish_qs_profile_state()` to avoid writing/chmod/cmp/rm every second when unchanged, switches `screen_on()` to built-in `read -r` (0 forks), and sleeps `3s` while screen is off.
- Bumped Engine payload version from `007` to `008`.

## V25.91 (Kernel Settings: Kernel-Owned Values Only)
- Updated **CPU GOVERNOR** and **GPU CONTROL** in **Kernel Settings** (`KernelSettingsReader.kt`) to display only kernel-provided capabilities (**available governors** and **available frequencies** in **MHz**), removing live/current governor, current frequency, current mode min/max bounds, and `default_pwrlevel` (already shown on the **HOME** CPU/GPU cards).

## V25.90 (HOME Banner Spacing)
- Kept the empty `dashboardHomeHeading` `TextView` permanently `GONE` and reduced the top margin of the first **HOME** card (**CPU**) from `16dp` to `6dp` (plus `pages[0]` top padding `4dp` → `2dp`) so the gap below the sticky banner is tight and balanced (`MainActivity.kt`).

## V25.89 (Kernel Settings Units)
- Formatted CPU bounds (`CPU GOVERNOR`), GPU frequencies (`GPU CONTROL`), and CAF boost frequencies (`CAF CPU BOOST`) in **MHz**, and boost duration/interval parameters (`*_ms`) in **ms** (`KernelSettingsReader.kt`).

## V25.88 (Output APK Name)
- Renamed the release build output APK from `ROGMANAGER-RELEASE-1.0.apk` to **`ROGMANAGER v-1.0.apk`** (`scripts/build.sh`, `README.md`).

## V25.87 (Documentation Cleanup)
- Removed 12 legacy per-version `V25.74`–`V25.79` changelog/validation files and consolidated release history into this single `CHANGELOG.md`.
- Synchronized `README.md` with current **V25.87** identity, `ROGMANAGER-RELEASE-1.0.apk`, Engine payload `007`, and current feature set.

## V25.86 (Battery Monitor Alignment)
- Notification `Screen on` / `Screen off` percentages now show battery usage (`lostOnPercent%` / `lostOffPercent%`), matching FKM while leaving refresh intervals unchanged.
- Guarded `BatteryMonitorMetrics.kt` against missing/invalid sticky `ACTION_BATTERY_CHANGED` broadcasts (`level` outside `1..100`) and cleared stale pre-reboot `battery_level` anchors to prevent false `Idle drain` spikes.

## V25.85 (Kernel Settings, Home Banner, Notifications & Backup Pruning)
- Kept the Home header banner sticky on the front overview of tab **HOME** only, and hid it across all detail pages (`Battery Monitor`, `Kernel Settings`, etc.).
- Removed the redundant intermediate `System` detail page so tapping **SYSTEM** on **HOME** opens **Kernel Settings** directly.
- Moved **SOUND CONTROL** (with its **CONFIGURE SOUND CONTROL** button) to the top of **Kernel Settings**, and added read-only **GPU CONTROL** (`/sys/class/kgsl/kgsl-3d0/`) and **CAF CPU BOOST** (`/sys/module/cpu_boost/parameters/`, `/sys/module/cpu_input_boost/parameters/`) cards.
- Automatically dismisses FPS (`8703`) and PerfMon (`8704`) notifications when their floating windows are hidden and not recording; uses silent `IMPORTANCE_MIN` channels while active.
- Automatically prunes older `pre-v042-*` snapshots under `/data/adb/rog_manager-backups/` after a successful engine upgrade (`install-root.sh`), keeping only the latest backup recorded in `.standalone-backup-path`.
- Bumped Engine payload version from `006` to `007`.

## V25.84 (Per-App Profiles & Toast Polish)
- Shortened mode-change toast duration directly from `4.5s` to `2.5s` (`ToastReceiver.java`).
- Added **Restore toast for all modes** toggle (`TOAST_ALL=0|1`, default `0`) and a formal English **Settings Overview** card at the bottom of **App Profile Settings**.
- Aligned mode picker labels with Tab R.O.G (**Battery** / `Low power`, **Balance** / `Daily use`, **Performance** / `Max response`) while keeping backend keys unchanged.
- Excluded launchers and `com.kynos88.rog` from all three automatic profile modes in `gamed.sh`.
- Bumped Engine payload version from `005` to `006`.

## V25.80–V25.83 (App Profiles, Telemetry & Stability)
- Replaced FPS History variance (`FPS²`) with **STD DEV** (`FPS`) and split `TEMP MEAN`/`TEMP MAX` into **Batt** and **CPU** max temperature summaries.
- Fixed `BatteryMonitorMetrics.kt` double-counting anchor bug and bumped Engine payload version `004` → `005`.
- Fixed Net Switcher spinner visibility on repeat taps, `showProfileActions` in-place refresh, stale `gamed.sh` PID restart on runtime refresh, `util.sh` `.bin/<applet>` race, and `--user 0` toast broadcasts.

## V25.74–V25.79 (Core Engine & Signer Foundation)
- Re-pinned release builds strictly to the canonical Download keystore (`/storage/emulated/0/Download/ROG-MANAGER-RELEASE-KEY/rog-manager-release.p12`, SHA-256 `2a03157fd24ec94010a16aa18feab23a9dfb042e7ba338a14d2f4617fc803cea`) with preflight key verification.
- Dynamic OPP-based CPU/GPU mode resolution (`battery`, `balance`, `gaming` / Performance), shared one-second whole-degree thermal snapshot, FastCharging thermal-hold layout (`BAT`, `PMIC`, `QUIET`, `CCL`), reversible Disable Thermal, App Freezer, Device Faker (`rog_manager_zygisk`), Sound Control, Debug Report ZIP export, and Liquid Glass UI.

## Battery Monitor Notification — Percentage Reference (ROG MANAGER)
Documented exact formulas and data sources from `BatteryMonitorService.kt` and `BatteryMonitorMetrics.kt` (`battery_events_v2`):
- **Top battery level (`XX%`)**: Current battery level from Android's sticky `ACTION_BATTERY_CHANGED` broadcast (`level`, `1..100`).
- **`Active: X.XX%/h`**: Screen-on discharge rate while unplugged — `battery_lost_during_screen_on / (screen_on_duration / 3_600_000.0)` (computed once `screen_on_duration >= 60s`).
- **`Idle: X.XX%/h`**: Screen-off discharge rate while unplugged — `battery_lost_during_screen_off / (screen_off_duration / 3_600_000.0)` (computed once `screen_off_duration >= 60s`).
- **`Screen on: ... (X%)`**: Total battery percentage **dropped** during screen-on time while unplugged (`lostOnPercent%`, sum of `max(0, saved_level - current_level)`), not share of elapsed time.
- **`Screen off: ... (X%)`**: Total battery percentage **dropped** during screen-off time while unplugged (`lostOffPercent%`, sum of `max(0, saved_level - current_level)`), not share of elapsed time.
- **`Deep sleep: ... (XX.XX%)`**: Share of screen-off time where the CPU was suspended — `deep_sleep_millis * 100 / screen_off_duration` (`deep = wall - awake`, using monotonic `elapsedRealtime()` and `uptimeMillis()`).
- **`Awake: ... (XX.XX%)`**: Share of screen-off time where the CPU stayed awake — `idle_awake_millis * 100 / screen_off_duration` (`Deep sleep % + Awake % = 100%` of `Screen off`).

## Validation Status
Source package only: Gradle build, APK signing verification, and device runtime validation are **NOT TESTED** in the source-packaging VM and must be run in Termux (`bash build-termux.sh`) on the target device.

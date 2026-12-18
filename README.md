# ROG MANAGER Beta 1.0 — R8 Hail App Freezer WIP

Audited working source for the R8 App Freezer continuation. This archive is not yet a release candidate: Android compilation, APK/AIO pairing, and physical-device validation remain release gates.

## Project identity

- Product and launcher label: **ROG MANAGER**
- Release label: **ROG MANAGER Beta 1.0**
- Android application ID: `com.kynos88.rog`
- Kotlin namespace: `com.kynos88.rog` (canonical Kotlin namespace)
- KernelSU AIO module ID: `rog_manager`
- Embedded engine module ID: `rog_manager_engine`
- Interface: native Android UI (Battery, Charging, ROG, FPS, Settings); no WebUI

The canonical release identity is maintained in `version.properties`: APK, AIO, and engine version codes are `1/1/1`. Internal payload schema and stage markers are separate compatibility contracts.

**APK dan AIO wajib menggunakan nama versi yang sama** untuk satu rilis Beta 1.0. Keduanya diterbitkan sebagai satu pasangan rilis; AIO memuat APK yang telah diverifikasi dan harus cocok byte-for-byte dengan APK hasil build.

## Current R8 work status

See `R8-HAIL-APP-FREEZER-STATUS.md`, `docs/audit/17-r8-hail-full-audit-2026-12-17.md`, and `reports/R8-two-pass-test-summary.md`. The archive root is `ROG-MANAGER-BETA1.0-R8-HAIL-APP-FREEZER/`; no active build script should refer to the former `ROUND3-WORK` directory name.

## Build and packaging

Canonical Termux entry point:

```sh
bash build-termux.sh
```

It delegates to `scripts/build.sh`, which performs source checks, builds the APK, verifies application identity and signing certificate, checks APK/source payload pairing, packages the KernelSU AIO from `aio-template/` and the current payload, and publishes the pair only after validation.

For AIO packaging alone:

```sh
bash scripts/package-aio.sh <verified-beta1.0.apk> <output.zip>
```

Required build environment: Java 21, Gradle, Android SDK platform 36, `apkanalyzer`, `apksigner`, `zip`, `unzip`, `sha256sum`, and Termux clipboard utilities.

## App Freezer (ROG tab)

The ROG tab includes **APP FREEZER**, a Hail-inspired native freeze/restore workflow. It lists installed apps, supports search, and uses the approved root shell. A persistent root-owned ledger at `/data/adb/rog_manager/rog/app_freezer_owned.list` records only packages ROG successfully disabled. Restore re-enables only ROG-owned packages; apps already disabled by Android or another tool are not claimed. AIO uninstall and its boot recovery restore every ledger entry before deleting the APK or runtime. They also restore captured CPU/GPU and non-CPU/GPU ROG Mode values, Fast Charging ownership journals, and thermal daemon state before final purge. System apps are hidden by default; core Android packages and the active Home launcher are protected. This first implementation provides the Disable/Restore method only; it does not implement Hail Suspend, Hide, Shizuku, Device Owner, tags, or automatic freeze.

## Disable Thermal behavior

The **FPS** tab provides direct access to **PerfMon Floating Window** configuration. **Settings** holds Generate Debug Report, Report History, Refresh Root & Module Status, Themes and the Telegram link; Home carries none of these controls.

Battery Monitor statistics, session history, and reset controls are kept on the Battery Monitor detail page; its Options dialog contains configuration only. RAM and ZRAM are displayed in GiB on both Home and detail views.

The native **ROG** tab exposes a **Disable Thermal** switch (the Quick Settings tile uses the same `backend.sh thermal_set` route) with a deliberately narrow scope:

- ON snapshots the original init service states, then stops only `mi_thermald` and `vendor.thermal-engine`.
- `vendor.thermal-hal` remains running. No thermal zone, trip point, cooling device, sysfs limit, or kernel thermal control is written.
- OFF restores only the two services that were running in the saved snapshot; services originally stopped or absent remain unchanged.
- An explicit ON state is reapplied after boot completion. AIO uninstall and its recovery hook restore the saved service state before runtime purge.
- GPU sensor matching includes the vayu `gpuss-0-lowf` name. Thermal tuning guards ignore disabled zones and invalid/sentinel readings such as `274000`.

This switch suspends two Xiaomi userspace daemons; it does not disable kernel thermal protection and it does not guarantee that every vendor thermal policy is bypassed. Heavy-load and charging validation must be performed on-device before daily use.

## Safety

- Build scripts do not install APKs, flash modules, or reboot the device.
- Existing output artifacts are not overwritten.
- AIO is assembled from the current template and payload, not from an older ZIP.
- Embedded APK and payload pairing are checked before publication.
- Target-device validation remains a separate required gate.

## Source layout

- `app/` — native Android app and canonical payload assets.
- `aio-template/` — KernelSU AIO template.
- `scripts/build.sh` — canonical release runner.
- `scripts/package-aio.sh` — canonical AIO packager.
- `tests/` — source, contract, mock, and regression tests.
- `docs/audit/` — source audit and historical audit records.

## Runtime logs and recovery

Log Fast Charging utama berada di `/data/adb/rog_manager/fc/fastcharge.log`. Proses recovery terbatas pada pemulihan state yang dimiliki ROG MANAGER; restore dilakukan secara terverifikasi dan kegagalan restore mempertahankan jurnal serta hook pemulihan untuk percobaan berikutnya.

## Latest FKM-style CPU/Battery follow-up

The CPU dashboard now restores per-core CPU0..CPU7 telemetry in a four-column grid with a compact Little/Big/Prime summary. The Battery card includes measured current, voltage, and derived power, and the reader discovers vendor-named battery supplies. See `docs/R8-FKM-CPU-BATTERY-IMPLEMENTATION.md` and `reports/R8-FKM-CPU-BATTERY-PASS1.log` / `PASS2.log`. This remains a source WIP until Android build and physical-device validation are complete.

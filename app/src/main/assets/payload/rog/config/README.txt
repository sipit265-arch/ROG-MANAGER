Anymore ROG Switcher user configuration is stored in this module-local directory.

current_mode   - last active mode (battery, balance, gaming)
mode_info      - mode detail snapshot
app_profiles   - per-app mode profiles
spoof_apps     - per-app device spoof profile assignments
spoof_cfg      - global Custom fallback identity
spoof_custom_apps - per-app Custom identity fields
tuning/        - adaptive preset apply status and one-time legacy profile backups
lang           - ROG MANAGER language (en or id)

In-place updates preserve existing files and only add missing defaults. The uninstaller does not recursively delete the legacy /data/adb/anymore_rog directory. Legacy Game List data is not imported. When no saved app_profiles exist, the first boot seeds the requested Mobile Legends profile (Gaming) with Balance restore; existing per-app settings always take precedence.

The Battery, Balance, and Gaming modes apply their built-in presets automatically. There is no separate manual CPU/GPU tuning feature exposed by the AIO module. Battery, Balance, and Gaming remain the only built-in modes.

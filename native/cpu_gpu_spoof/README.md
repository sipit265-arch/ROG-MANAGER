# ROG MANAGER — Clean-Room CPU / GPU Spoofer (C++/NDK Zygisk Skeleton)

This directory contains a **clean-room C++20/NDK Zygisk skeleton** designed to pair with:
- UI: `CPU / GPU SPOOFER` card in the ROG tab (`MainActivity.kt`)
- Backend helper: `app/src/main/assets/payload/rog/cpu_gpu_spoof.sh`
- Runtime config: `/data/adb/rog_manager/rog/cpu_gpu_spoof.conf` (`package|cpu_preset|gpu_preset|novk|enabled`)

The existing prebuilt Device Faker binary (`app/src/main/assets/payload/rog/zygisk/arm64-v8a.so`) is intentionally left untouched.

## Architecture
- **CPU Spoof (`src/cpu_mount.cpp`)**: Bind-mounts a pre-generated `/proc/cpuinfo` template from `/data/adb/rog_manager/rog/cpuinfo_templates/<preset>.cpuinfo` inside the target app's mount namespace during `preAppSpecialize`. If GPU spoof is not enabled for that app, the module requests `DLCLOSE_MODULE_LIBRARY` immediately so nothing stays resident.
- **GPU Spoof (`src/gpu_hook.cpp`)**: Provides clean-room hook stubs for:
  - OpenGL ES: `glGetString(GL_VENDOR / GL_RENDERER)`
  - Vulkan: `vkGetPhysicalDeviceProperties` (skipped cleanly when `novk=1`)

## Important Warnings
- **Anti-cheat detection:** Resident inline GPU hooks are detectable. Do **not** enable GPU spoofing on competitive or anti-cheat-protected games.
- **Android 16 / ARMv8.5 (BTI/PAC):** When wiring an inline hook library (e.g., ShadowHook or Dobby), ensure it preserves BTI landing instructions (`bti c`/`bti jc`) and avoids leaving `RWX` pages mapped to prevent `SIGILL` crashes at launch.

## Building with Android NDK (arm64-v8a)
1. Place `zygisk.hpp` (from your Zygisk provider SDK) into `native/cpu_gpu_spoof/third_party/`.
2. Optionally link a BTI-safe inline hook engine (e.g., ShadowHook or Dobby) and define `-DROG_WITH_SHADOWHOOK=1` or `-DROG_WITH_DOBBY=1`.
3. Configure & build:
   ```sh
   cmake -S native/cpu_gpu_spoof -B build-cpu-gpu-spoof \
     -DCMAKE_TOOLCHAIN_FILE="$ANDROID_NDK_HOME/build/cmake/android.toolchain.cmake" \
     -DANDROID_ABI=arm64-v8a \
     -DANDROID_PLATFORM=android-29
   cmake --build build-cpu-gpu-spoof --config Release
   ```

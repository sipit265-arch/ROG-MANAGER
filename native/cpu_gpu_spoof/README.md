# ROG MANAGER Device Faker Zygisk Bridge (Native)

CPU/GPU Spoofing (presets, `/proc/cpuinfo` bind mounts, and EGL/GLES/Vulkan hooks) was removed in V25.77.
This directory retains only the per-app **Device Faker** native source (`src/device_faker.cpp`, `src/device_faker.hpp`, `src/main.cpp`) reading `/data/adb/device_faker/config/config.toml`.

The prebuilt runtime binary at `app/src/main/assets/payload/rog/zygisk/arm64-v8a.so` is intentionally preserved as the active Zygisk bridge for Device Faker.

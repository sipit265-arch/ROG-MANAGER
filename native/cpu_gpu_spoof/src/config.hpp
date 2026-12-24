#pragma once

#include <string>

namespace rog::spoof {

struct AppSpoofConfig {
    std::string package_name;
    std::string cpu_preset;
    std::string gpu_preset;
    bool novk = false;
    bool enabled = false;

    bool has_cpu_spoof() const { return enabled && !cpu_preset.empty() && cpu_preset != "stock"; }
    bool has_gpu_spoof() const { return enabled && !gpu_preset.empty() && gpu_preset != "stock"; }
};

struct CpuIdentity {
    const char* soc_model;
    const char* soc_manufacturer;
    const char* hardware;
    const char* board;
    const char* platform;
    const char* chipname;
    const char* soc_id;
    const char* soc_family;
};

struct GpuIdentity {
    const char* gl_vendor;
    const char* gl_renderer;
    const char* vk_device_name;
    unsigned int vendor_id;
};

bool load_config_for_package(const std::string& package_name, AppSpoofConfig& out);
CpuIdentity resolve_cpu_identity(const std::string& cpu_preset);
GpuIdentity resolve_gpu_identity(const std::string& gpu_preset);

}  // namespace rog::spoof

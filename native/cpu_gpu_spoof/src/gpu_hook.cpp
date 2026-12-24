#include "gpu_hook.hpp"

#include <android/log.h>
#include <sys/system_properties.h>
#include <cstdint>
#include <cstring>

namespace rog::spoof {

namespace {
constexpr const char* kTag = "RogCpuGpuSpoof";
constexpr unsigned int kGL_VENDOR = 0x1F00;
constexpr unsigned int kGL_RENDERER = 0x1F01;

struct VkPhysicalDevicePropertiesPartial {
    uint32_t apiVersion;
    uint32_t driverVersion;
    uint32_t vendorID;
    uint32_t deviceID;
    uint32_t deviceType;
    char deviceName[256];
};

using GlGetStringFn = const unsigned char* (*)(unsigned int name);
using EglGetProcAddrFn = void* (*)(const char* procname);
using VkGetPropsFn = void (*)(void* physicalDevice, void* pProperties);
using SysPropGetFn = int (*)(const char* name, char* value);
using SysPropCallback = void (*)(void* cookie, const char* name, const char* value, uint32_t serial);
using SysPropReadCallbackFn = void (*)(const prop_info* pi, SysPropCallback callback, void* cookie);

CpuIdentity g_active_cpu{nullptr, nullptr, nullptr, nullptr, nullptr, nullptr, nullptr, nullptr};
GpuIdentity g_active_gpu{nullptr, nullptr, nullptr, 0};

GlGetStringFn g_orig_glGetString = nullptr;
EglGetProcAddrFn g_orig_eglGetProcAddress = nullptr;
VkGetPropsFn g_orig_vkGetPhysicalDeviceProperties = nullptr;
SysPropGetFn g_orig_sys_prop_get = nullptr;
SysPropReadCallbackFn g_orig_sys_prop_read_callback = nullptr;

const char* lookup_spoof_prop(const char* name) {
    if (!name || !g_active_cpu.soc_model) return nullptr;
    if (std::strcmp(name, "ro.soc.model") == 0) return g_active_cpu.soc_model;
    if (std::strcmp(name, "ro.soc.manufacturer") == 0) return g_active_cpu.soc_manufacturer;
    if (std::strcmp(name, "ro.board.platform") == 0) return g_active_cpu.platform;
    if (std::strcmp(name, "ro.hardware") == 0) return g_active_cpu.hardware;
    if (std::strcmp(name, "ro.hardware.chipname") == 0) return g_active_cpu.chipname;
    if (std::strcmp(name, "ro.product.board") == 0) return g_active_cpu.board;
    if (std::strcmp(name, "ro.boot.hardware") == 0) return g_active_cpu.hardware;
    if (std::strcmp(name, "ro.vendor.qti.soc_model") == 0) return g_active_cpu.soc_model;
    if (std::strcmp(name, "ro.vendor.qti.soc_name") == 0) return g_active_cpu.chipname;
    if (std::strcmp(name, "ro.boot.soc_model") == 0) return g_active_cpu.soc_model;
    return nullptr;
}

int write_prop(char* value, const char* replacement) {
    if (!value || !replacement) return 0;
    size_t len = std::strlen(replacement);
    if (len >= 92) len = 91;
    std::memcpy(value, replacement, len);
    value[len] = '\0';
    return static_cast<int>(len);
}

const unsigned char* hook_glGetString(unsigned int name) {
    if (name == kGL_VENDOR && g_active_gpu.gl_vendor) {
        return reinterpret_cast<const unsigned char*>(g_active_gpu.gl_vendor);
    }
    if (name == kGL_RENDERER && g_active_gpu.gl_renderer) {
        return reinterpret_cast<const unsigned char*>(g_active_gpu.gl_renderer);
    }
    return g_orig_glGetString ? g_orig_glGetString(name) : nullptr;
}

void* hook_eglGetProcAddress(const char* procname) {
    if (procname && std::strcmp(procname, "glGetString") == 0 && g_active_gpu.gl_renderer) {
        return reinterpret_cast<void*>(&hook_glGetString);
    }
    return g_orig_eglGetProcAddress ? g_orig_eglGetProcAddress(procname) : nullptr;
}

void hook_vkGetPhysicalDeviceProperties(void* physicalDevice, void* pProperties) {
    if (g_orig_vkGetPhysicalDeviceProperties) {
        g_orig_vkGetPhysicalDeviceProperties(physicalDevice, pProperties);
    }
    if (pProperties && g_active_gpu.vk_device_name) {
        auto* props = static_cast<VkPhysicalDevicePropertiesPartial*>(pProperties);
        if (g_active_gpu.vendor_id != 0) props->vendorID = g_active_gpu.vendor_id;
        std::strncpy(props->deviceName, g_active_gpu.vk_device_name, sizeof(props->deviceName) - 1);
        props->deviceName[sizeof(props->deviceName) - 1] = '\0';
    }
}

int hook_sys_prop_get(const char* name, char* value) {
    if (const char* rep = lookup_spoof_prop(name)) {
        return write_prop(value, rep);
    }
    return g_orig_sys_prop_get ? g_orig_sys_prop_get(name, value) : 0;
}

struct PropCallbackCtx {
    SysPropCallback orig_cb;
    void* orig_cookie;
};

void spoof_prop_callback_trampoline(void* cookie, const char* name, const char* value, uint32_t serial) {
    auto* ctx = static_cast<PropCallbackCtx*>(cookie);
    if (!ctx || !ctx->orig_cb) return;
    if (const char* rep = lookup_spoof_prop(name)) {
        ctx->orig_cb(ctx->orig_cookie, name, rep, serial);
        return;
    }
    ctx->orig_cb(ctx->orig_cookie, name, value, serial);
}

void hook_sys_prop_read_callback(const prop_info* pi, SysPropCallback callback, void* cookie) {
    if (!g_orig_sys_prop_read_callback) return;
    if (!callback || !g_active_cpu.soc_model) {
        g_orig_sys_prop_read_callback(pi, callback, cookie);
        return;
    }
    PropCallbackCtx ctx{callback, cookie};
    g_orig_sys_prop_read_callback(pi, &spoof_prop_callback_trampoline, &ctx);
}
}  // namespace

void set_active_spoof_config(const AppSpoofConfig& cfg) {
    if (cfg.has_cpu_spoof()) g_active_cpu = resolve_cpu_identity(cfg.cpu_preset);
    if (cfg.has_gpu_spoof()) g_active_gpu = resolve_gpu_identity(cfg.gpu_preset);
    __android_log_print(ANDROID_LOG_INFO, kTag, "Active spoof config set for %s (cpu=%s, gpu=%s, novk=%d)",
                        cfg.package_name.c_str(), cfg.cpu_preset.c_str(), cfg.gpu_preset.c_str(), cfg.novk ? 1 : 0);
}

void* get_hook_glGetString() { return reinterpret_cast<void*>(&hook_glGetString); }
void* get_hook_eglGetProcAddress() { return reinterpret_cast<void*>(&hook_eglGetProcAddress); }
void* get_hook_vkGetPhysicalDeviceProperties() { return reinterpret_cast<void*>(&hook_vkGetPhysicalDeviceProperties); }
void* get_hook_sys_prop_get() { return reinterpret_cast<void*>(&hook_sys_prop_get); }
void* get_hook_sys_prop_read_callback() { return reinterpret_cast<void*>(&hook_sys_prop_read_callback); }

void** get_orig_glGetString_slot() { return reinterpret_cast<void**>(&g_orig_glGetString); }
void** get_orig_eglGetProcAddress_slot() { return reinterpret_cast<void**>(&g_orig_eglGetProcAddress); }
void** get_orig_vkGetPhysicalDeviceProperties_slot() { return reinterpret_cast<void**>(&g_orig_vkGetPhysicalDeviceProperties); }
void** get_orig_sys_prop_get_slot() { return reinterpret_cast<void**>(&g_orig_sys_prop_get); }
void** get_orig_sys_prop_read_callback_slot() { return reinterpret_cast<void**>(&g_orig_sys_prop_read_callback); }

}  // namespace rog::spoof

#include "cpu_mount.hpp"

#include <android/log.h>
#include <sys/mount.h>
#include <unistd.h>

#include <cerrno>
#include <cstring>

namespace rog::spoof {

namespace {
constexpr const char* kTag = "RogCpuGpuSpoof";
constexpr const char* kPrimaryTemplateDir = "/data/adb/rog_manager/rog/config/cpuinfo_templates";
constexpr const char* kFallbackTemplateDir = "/data/adb/rog_manager/rog/cpuinfo_templates";

bool try_bind_mount(const std::string& src, const char* dst, const char* label) {
    if (::access(src.c_str(), R_OK) != 0) {
        __android_log_print(ANDROID_LOG_WARN, kTag,
                            "template missing for %s: %s (%s)",
                            label, src.c_str(), std::strerror(errno));
        return false;
    }
    if (::access(dst, F_OK) != 0) {
        __android_log_print(ANDROID_LOG_WARN, kTag,
                            "target missing for %s: %s (%s)",
                            label, dst, std::strerror(errno));
        return false;
    }
    if (::mount(src.c_str(), dst, nullptr, MS_BIND, nullptr) == 0) {
        __android_log_print(ANDROID_LOG_INFO, kTag, "Mounted %s -> %s", label, dst);
        return true;
    }
    __android_log_print(ANDROID_LOG_WARN, kTag, "bind mount %s -> %s failed: %s",
                        src.c_str(), dst, std::strerror(errno));
    return false;
}
}  // namespace

bool mount_cpuinfo_override(const std::string& cpu_preset) {
    if (cpu_preset.empty() || cpu_preset == "stock") return false;

    std::string dir = kPrimaryTemplateDir;
    std::string tpl = dir + "/" + cpu_preset + ".cpuinfo";
    if (::access(tpl.c_str(), R_OK) != 0) {
        int primary_err = errno;
        std::string fallback_dir = kFallbackTemplateDir;
        std::string fallback = fallback_dir + "/" + cpu_preset + ".cpuinfo";
        if (::access(fallback.c_str(), R_OK) != 0) {
            __android_log_print(ANDROID_LOG_WARN, kTag,
                                "cpuinfo template unreadable: %s (%s) and %s (%s)",
                                tpl.c_str(), std::strerror(primary_err),
                                fallback.c_str(), std::strerror(errno));
            dir = kPrimaryTemplateDir;
        } else {
            dir = fallback_dir;
            tpl = fallback;
        }
    }

    bool ok = false;
    if (try_bind_mount(tpl, "/proc/cpuinfo", "cpuinfo")) {
        __android_log_print(ANDROID_LOG_INFO, kTag, "CPU spoof mounted for preset=%s (%s)",
                            cpu_preset.c_str(), tpl.c_str());
        ok = true;
    }

    // Always attempt Qualcomm sysfs soc0 bind mounts (used directly by DevCheck Pro),
    // even if /proc/cpuinfo was already mounted or failed in this namespace.
    ok |= try_bind_mount(dir + "/" + cpu_preset + ".soc0_machine", "/sys/devices/soc0/machine", "soc0/machine");
    ok |= try_bind_mount(dir + "/" + cpu_preset + ".soc0_soc_id", "/sys/devices/soc0/soc_id", "soc0/soc_id");
    ok |= try_bind_mount(dir + "/" + cpu_preset + ".soc0_family", "/sys/devices/soc0/family", "soc0/family");
    return ok;
}

}  // namespace rog::spoof

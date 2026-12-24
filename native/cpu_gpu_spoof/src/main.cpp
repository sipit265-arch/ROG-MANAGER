#include <android/log.h>
#include <sys/sysmacros.h>
#include <sys/types.h>
#include <unistd.h>

#include <cstdint>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <string>
#include <unordered_set>
#include <vector>

#include "config.hpp"
#include "cpu_mount.hpp"
#include "device_faker.hpp"
#include "gpu_hook.hpp"

#if __has_include("zygisk.hpp")
#include "zygisk.hpp"
#define HAS_ZYGISK_HEADER 1
#else
#define HAS_ZYGISK_HEADER 0
#endif

namespace {
constexpr const char* kTag = "RogManagerZygisk";

struct MappedLib {
    dev_t dev;
    ino_t inode;
    std::string path;
};

bool write_all(int fd, const void* buf, size_t len) {
    const uint8_t* p = static_cast<const uint8_t*>(buf);
    while (len > 0) {
        ssize_t n = ::write(fd, p, len);
        if (n <= 0) return false;
        p += static_cast<size_t>(n);
        len -= static_cast<size_t>(n);
    }
    return true;
}

bool read_all(int fd, void* buf, size_t len) {
    uint8_t* p = static_cast<uint8_t*>(buf);
    while (len > 0) {
        ssize_t n = ::read(fd, p, len);
        if (n <= 0) return false;
        p += static_cast<size_t>(n);
        len -= static_cast<size_t>(n);
    }
    return true;
}

bool write_str(int fd, const std::string& s) {
    uint32_t len = static_cast<uint32_t>(s.size());
    if (!write_all(fd, &len, sizeof(len))) return false;
    return len == 0 || write_all(fd, s.data(), len);
}

bool read_str(int fd, std::string& s) {
    uint32_t len = 0;
    if (!read_all(fd, &len, sizeof(len))) return false;
    if (len > 4096) return false;
    s.assign(len, '\0');
    return len == 0 || read_all(fd, s.data(), len);
}

bool write_bool(int fd, bool v) {
    uint8_t b = v ? 1 : 0;
    return write_all(fd, &b, sizeof(b));
}

bool read_bool(int fd, bool& v) {
    uint8_t b = 0;
    if (!read_all(fd, &b, sizeof(b))) return false;
    v = (b != 0);
    return true;
}

void rog_companion_handler(int fd) {
    std::string pkg;
    if (!read_str(fd, pkg) || pkg.empty()) {
        ::close(fd);
        return;
    }

    rog::faker::DeviceFakerConfig fcfg;
    bool has_faker = rog::faker::load_device_faker_for_package(pkg, fcfg);

    rog::spoof::AppSpoofConfig cfg;
    bool has_cpu_gpu = rog::spoof::load_config_for_package(pkg, cfg) && cfg.enabled &&
                       (cfg.has_cpu_spoof() || cfg.has_gpu_spoof());

    bool ok = true;
    ok = ok && write_bool(fd, has_faker);
    if (has_faker) {
        ok = ok && write_str(fd, fcfg.package_name);
        ok = ok && write_str(fd, fcfg.manufacturer);
        ok = ok && write_str(fd, fcfg.brand);
        ok = ok && write_str(fd, fcfg.market_name);
        ok = ok && write_str(fd, fcfg.model);
        ok = ok && write_str(fd, fcfg.device);
        ok = ok && write_str(fd, fcfg.product);
        ok = ok && write_str(fd, fcfg.fingerprint);
        ok = ok && write_str(fd, fcfg.build_id);
    }

    ok = ok && write_bool(fd, has_cpu_gpu);
    if (has_cpu_gpu) {
        ok = ok && write_str(fd, cfg.package_name);
        ok = ok && write_str(fd, cfg.cpu_preset);
        ok = ok && write_str(fd, cfg.gpu_preset);
        ok = ok && write_bool(fd, cfg.novk);
        ok = ok && write_bool(fd, cfg.enabled);
    }

    (void)ok;
    ::close(fd);
}

void set_build_string_field(JNIEnv* env, jclass cls, const char* field_name, const char* value) {
    if (!env || !cls || !field_name || !value || value[0] == '\0') return;
    jfieldID fid = env->GetStaticFieldID(cls, field_name, "Ljava/lang/String;");
    if (!fid) { env->ExceptionClear(); return; }
    jstring jval = env->NewStringUTF(value);
    if (!jval) { env->ExceptionClear(); return; }
    env->SetStaticObjectField(cls, fid, jval);
    env->DeleteLocalRef(jval);
}

void apply_device_faker_overrides(JNIEnv* env, const rog::faker::DeviceFakerConfig& fcfg) {
    if (!env || !fcfg.has_any_override()) return;
    jclass cls = env->FindClass("android/os/Build");
    if (!cls) { env->ExceptionClear(); return; }
    if (!fcfg.manufacturer.empty()) set_build_string_field(env, cls, "MANUFACTURER", fcfg.manufacturer.c_str());
    if (!fcfg.brand.empty())        set_build_string_field(env, cls, "BRAND", fcfg.brand.c_str());
    if (!fcfg.model.empty())        set_build_string_field(env, cls, "MODEL", fcfg.model.c_str());
    if (!fcfg.device.empty())       set_build_string_field(env, cls, "DEVICE", fcfg.device.c_str());
    if (!fcfg.product.empty())      set_build_string_field(env, cls, "PRODUCT", fcfg.product.c_str());
    if (!fcfg.fingerprint.empty())  set_build_string_field(env, cls, "FINGERPRINT", fcfg.fingerprint.c_str());
    if (!fcfg.build_id.empty())     set_build_string_field(env, cls, "ID", fcfg.build_id.c_str());
    env->DeleteLocalRef(cls);
    __android_log_print(ANDROID_LOG_INFO, kTag,
                        "Applied Device Faker for %s: %s %s (%s)",
                        fcfg.package_name.c_str(),
                        fcfg.brand.c_str(),
                        fcfg.model.c_str(),
                        fcfg.device.c_str());
}

void apply_build_soc_overrides(JNIEnv* env, const rog::spoof::AppSpoofConfig& cfg) {
    if (!env || !cfg.has_cpu_spoof()) return;
    auto cid = rog::spoof::resolve_cpu_identity(cfg.cpu_preset);
    if (!cid.soc_model) return;
    jclass cls = env->FindClass("android/os/Build");
    if (!cls) { env->ExceptionClear(); return; }
    set_build_string_field(env, cls, "SOC_MODEL", cid.soc_model);
    set_build_string_field(env, cls, "SOC_MANUFACTURER", cid.soc_manufacturer);
    set_build_string_field(env, cls, "HARDWARE", cid.hardware);
    set_build_string_field(env, cls, "BOARD", cid.board);
    env->DeleteLocalRef(cls);
    __android_log_print(ANDROID_LOG_INFO, kTag, "Applied Build.SOC spoof for %s: %s",
                        cfg.package_name.c_str(), cid.soc_model);
}

bool is_target_lib(const char* path) {
    if (!path) return false;
    if (std::strstr(path, "rog_cpu_gpu_spoof") != nullptr ||
        std::strstr(path, "rog_manager_zygisk") != nullptr) {
        return false;
    }
    if (std::strstr(path, ".so") == nullptr) return false;
    return std::strstr(path, "libandroid_runtime.so") != nullptr ||
           std::strstr(path, "libhwui.so") != nullptr ||
           std::strstr(path, "libEGL.so") != nullptr ||
           std::strstr(path, "libGLESv2.so") != nullptr ||
           std::strstr(path, "libGLESv3.so") != nullptr ||
           std::strstr(path, "libvulkan.so") != nullptr ||
           std::strstr(path, "libnativehelper.so") != nullptr ||
           std::strstr(path, "libbase.so") != nullptr ||
           std::strstr(path, "libart.so") != nullptr ||
           std::strstr(path, "/data/app/") != nullptr;
}

std::vector<MappedLib> collect_target_libs() {
    std::vector<MappedLib> out;
    std::unordered_set<unsigned long long> seen;
    FILE* fp = std::fopen("/proc/self/maps", "r");
    if (!fp) return out;

    char line[1024];
    while (std::fgets(line, sizeof(line), fp)) {
        char perms[8] = {};
        unsigned int maj = 0, min = 0;
        unsigned long long inode = 0;
        char path[512] = {};
        int matched = std::sscanf(line, "%*lx-%*lx %7s %*lx %x:%x %llu %511[^\n]",
                                  perms, &maj, &min, &inode, path);
        if (matched < 5 || inode == 0) continue;
        if (!is_target_lib(path)) continue;
        if (seen.insert(inode).second) {
            out.push_back({makedev(maj, min), static_cast<ino_t>(inode), path});
        }
    }
    std::fclose(fp);
    return out;
}
}  // namespace

#if HAS_ZYGISK_HEADER
class RogUnifiedZygiskModule : public zygisk::ModuleBase {
public:
    void onLoad(zygisk::Api* api, JNIEnv* env) override {
        api_ = api;
        env_ = env;
    }

    void preAppSpecialize(zygisk::AppSpecializeArgs* args) override {
        if (!args || !args->nice_name) return;
        const char* raw_pkg = env_->GetStringUTFChars(args->nice_name, nullptr);
        if (!raw_pkg) return;
        std::string pkg(raw_pkg);
        env_->ReleaseStringUTFChars(args->nice_name, raw_pkg);
        auto colon = pkg.find(':');
        if (colon != std::string::npos) pkg.resize(colon);

        int fd = api_->connectCompanion();
        if (fd < 0) {
            __android_log_print(ANDROID_LOG_WARN, kTag,
                                "connectCompanion failed for %s (fd=%d)", pkg.c_str(), fd);
            api_->setOption(zygisk::Option::DLCLOSE_MODULE_LIBRARY);
            return;
        }

        bool ok = write_str(fd, pkg);
        bool r_faker = false;
        if (ok && read_bool(fd, r_faker) && r_faker) {
            rog::faker::DeviceFakerConfig fcfg;
            ok = ok && read_str(fd, fcfg.package_name);
            ok = ok && read_str(fd, fcfg.manufacturer);
            ok = ok && read_str(fd, fcfg.brand);
            ok = ok && read_str(fd, fcfg.market_name);
            ok = ok && read_str(fd, fcfg.model);
            ok = ok && read_str(fd, fcfg.device);
            ok = ok && read_str(fd, fcfg.product);
            ok = ok && read_str(fd, fcfg.fingerprint);
            ok = ok && read_str(fd, fcfg.build_id);
            fcfg.enabled = true;
            if (ok && fcfg.has_any_override()) {
                faker_cfg_ = fcfg;
                has_faker_ = true;
            }
        }

        bool r_cg = false;
        if (ok && read_bool(fd, r_cg) && r_cg) {
            rog::spoof::AppSpoofConfig cfg;
            ok = ok && read_str(fd, cfg.package_name);
            ok = ok && read_str(fd, cfg.cpu_preset);
            ok = ok && read_str(fd, cfg.gpu_preset);
            ok = ok && read_bool(fd, cfg.novk);
            ok = ok && read_bool(fd, cfg.enabled);
            if (ok && cfg.enabled && (cfg.has_cpu_spoof() || cfg.has_gpu_spoof())) {
                active_cfg_ = cfg;
                has_cpu_gpu_ = true;
            }
        }
        ::close(fd);

        if (has_cpu_gpu_ && active_cfg_.has_cpu_spoof()) {
            rog::spoof::mount_cpuinfo_override(active_cfg_.cpu_preset);
        }

        if (!has_faker_ && !has_cpu_gpu_) {
            api_->setOption(zygisk::Option::DLCLOSE_MODULE_LIBRARY);
        }
    }

    void postAppSpecialize(const zygisk::AppSpecializeArgs*) override {
        if (!has_faker_ && !has_cpu_gpu_) return;

        if (has_faker_) {
            apply_device_faker_overrides(env_, faker_cfg_);
        }

        if (!has_cpu_gpu_) return;

        rog::spoof::set_active_spoof_config(active_cfg_);
        if (active_cfg_.has_cpu_spoof()) {
            apply_build_soc_overrides(env_, active_cfg_);
        }

        auto libs = collect_target_libs();
        for (const auto& lib : libs) {
            if (active_cfg_.has_cpu_spoof()) {
                api_->pltHookRegister(lib.dev, lib.inode, "__system_property_get",
                                      rog::spoof::get_hook_sys_prop_get(),
                                      rog::spoof::get_orig_sys_prop_get_slot());
                api_->pltHookRegister(lib.dev, lib.inode, "__system_property_read_callback",
                                      rog::spoof::get_hook_sys_prop_read_callback(),
                                      rog::spoof::get_orig_sys_prop_read_callback_slot());
            }
            if (active_cfg_.has_gpu_spoof()) {
                api_->pltHookRegister(lib.dev, lib.inode, "glGetString",
                                      rog::spoof::get_hook_glGetString(),
                                      rog::spoof::get_orig_glGetString_slot());
                api_->pltHookRegister(lib.dev, lib.inode, "eglGetProcAddress",
                                      rog::spoof::get_hook_eglGetProcAddress(),
                                      rog::spoof::get_orig_eglGetProcAddress_slot());
                if (!active_cfg_.novk) {
                    api_->pltHookRegister(lib.dev, lib.inode, "vkGetPhysicalDeviceProperties",
                                          rog::spoof::get_hook_vkGetPhysicalDeviceProperties(),
                                          rog::spoof::get_orig_vkGetPhysicalDeviceProperties_slot());
                }
            }
        }
        api_->pltHookCommit();
        __android_log_print(ANDROID_LOG_INFO, kTag,
                            "Unified Zygisk PLT hooks committed across %zu target libs for %s",
                            libs.size(), active_cfg_.package_name.c_str());
    }

private:
    zygisk::Api* api_ = nullptr;
    JNIEnv* env_ = nullptr;
    rog::faker::DeviceFakerConfig faker_cfg_{};
    rog::spoof::AppSpoofConfig active_cfg_{};
    bool has_faker_ = false;
    bool has_cpu_gpu_ = false;
};

REGISTER_ZYGISK_MODULE(RogUnifiedZygiskModule)
REGISTER_ZYGISK_COMPANION(rog_companion_handler)
#endif

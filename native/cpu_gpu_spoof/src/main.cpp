#include <android/log.h>
#include <unistd.h>

#include <cstdint>
#include <string>

#include "device_faker.hpp"

#if __has_include("zygisk.hpp")
#include "zygisk.hpp"
#define HAS_ZYGISK_HEADER 1
#else
#define HAS_ZYGISK_HEADER 0
#endif

namespace {
constexpr const char* kTag = "RogManagerZygisk";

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

    bool ok = write_bool(fd, has_faker);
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
}  // namespace

#if HAS_ZYGISK_HEADER
class RogDeviceFakerZygiskModule : public zygisk::ModuleBase {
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
        ::close(fd);

        if (!has_faker_) {
            api_->setOption(zygisk::Option::DLCLOSE_MODULE_LIBRARY);
        }
    }

    void postAppSpecialize(const zygisk::AppSpecializeArgs*) override {
        if (!has_faker_) return;
        apply_device_faker_overrides(env_, faker_cfg_);
    }

private:
    zygisk::Api* api_ = nullptr;
    JNIEnv* env_ = nullptr;
    rog::faker::DeviceFakerConfig faker_cfg_{};
    bool has_faker_ = false;
};

REGISTER_ZYGISK_MODULE(RogDeviceFakerZygiskModule)
REGISTER_ZYGISK_COMPANION(rog_companion_handler)
#endif

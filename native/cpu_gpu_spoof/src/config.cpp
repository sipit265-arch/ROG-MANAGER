#include "config.hpp"

#include <cstdio>
#include <cstring>
#include <sstream>

namespace rog::spoof {

namespace {
constexpr const char* kConfigPath = "/data/adb/rog_manager/rog/config/cpu_gpu_spoof.conf";
}  // namespace

bool load_config_for_package(const std::string& package_name, AppSpoofConfig& out) {
    if (package_name.empty()) return false;
    FILE* fp = std::fopen(kConfigPath, "r");
    if (!fp) return false;

    char line[512];
    bool found = false;
    while (std::fgets(line, sizeof(line), fp)) {
        size_t len = std::strlen(line);
        while (len > 0 && (line[len - 1] == '\n' || line[len - 1] == '\r')) {
            line[--len] = '\0';
        }
        if (len == 0 || line[0] == '#') continue;

        std::stringstream ss(line);
        std::string pkg, cpu, gpu, novk_s, enabled_s;
        if (!std::getline(ss, pkg, '|')) continue;
        if (pkg != package_name) continue;
        std::getline(ss, cpu, '|');
        std::getline(ss, gpu, '|');
        std::getline(ss, novk_s, '|');
        std::getline(ss, enabled_s, '|');

        out.package_name = pkg;
        out.cpu_preset = cpu.empty() ? "stock" : cpu;
        out.gpu_preset = gpu.empty() ? "stock" : gpu;
        out.novk = (novk_s == "1");
        out.enabled = (enabled_s == "1");
        found = true;
        break;
    }

    std::fclose(fp);
    return found;
}

CpuIdentity resolve_cpu_identity(const std::string& cpu_preset) {
    if (cpu_preset == "sd8e_g5")      return {"SM8850", "Qualcomm", "qcom", "canoe", "sm8850", "SM8850", "660", "Snapdragon"};
    if (cpu_preset == "sd8e")         return {"SM8750-AB", "Qualcomm", "qcom", "sun", "sm8750", "SM8750", "618", "Snapdragon"};
    if (cpu_preset == "sd8g3")        return {"SM8650", "Qualcomm", "qcom", "pineapple", "sm8650", "SM8650", "557", "Snapdragon"};
    if (cpu_preset == "sd8g2")        return {"SM8550", "Qualcomm", "qcom", "kalama", "sm8550", "SM8550", "519", "Snapdragon"};
    if (cpu_preset == "d9400p")       return {"MT6991+", "MediaTek", "mt6991", "mt6991", "mt6991", "MT6991+", "6991", "Dimensity"};
    if (cpu_preset == "d9400")        return {"MT6991", "MediaTek", "mt6991", "mt6991", "mt6991", "MT6991", "6991", "Dimensity"};
    if (cpu_preset == "d9300")        return {"MT6989", "MediaTek", "mt6989", "mt6989", "mt6989", "MT6989", "6989", "Dimensity"};
    if (cpu_preset == "d8350")        return {"MT6897", "MediaTek", "mt6897", "mt6897", "mt6897", "MT6897", "6897", "Dimensity"};
    if (cpu_preset == "kirin9030pro") return {"Kirin 9030 Pro", "HiSilicon", "kirin9030", "kirin9030", "kirin9030", "Kirin 9030 Pro", "9030", "Kirin"};
    if (cpu_preset == "kirin9020")    return {"Kirin 9020", "HiSilicon", "kirin9020", "kirin9020", "kirin9020", "Kirin 9020", "9020", "Kirin"};
    if (cpu_preset == "kirin9000s")   return {"Kirin 9000S", "HiSilicon", "kirin9000s", "kirin9000s", "kirin9000s", "Kirin 9000S", "9000", "Kirin"};
    if (cpu_preset == "kirin9000")    return {"Kirin 9000", "HiSilicon", "kirin9000", "kirin9000", "kirin9000", "Kirin 9000", "9000", "Kirin"};
    if (cpu_preset == "xring_o1")     return {"Xring O1", "Xiaomi", "xring_o1", "xring_o1", "xring_o1", "Xring O1", "101", "Xring"};
    if (cpu_preset == "xring_o3")     return {"Xring O3", "Xiaomi", "xring_o3", "xring_o3", "xring_o3", "Xring O3", "103", "Xring"};
    if (cpu_preset == "ex2400")       return {"Exynos 2400", "Samsung", "s5e9945", "s5e9945", "s5e9945", "Exynos 2400", "2400", "Exynos"};
    if (cpu_preset == "a18pro")       return {"Apple A18 Pro", "Apple", "Apple A18 Pro", "t8140", "t8140", "Apple A18 Pro", "8140", "Apple"};
    return {nullptr, nullptr, nullptr, nullptr, nullptr, nullptr, nullptr, nullptr};
}

GpuIdentity resolve_gpu_identity(const std::string& gpu_preset) {
    if (gpu_preset == "adreno840")       return {"Qualcomm", "Adreno (TM) 840", "Adreno (TM) 840", 0x5143};
    if (gpu_preset == "adreno830")       return {"Qualcomm", "Adreno (TM) 830", "Adreno (TM) 830", 0x5143};
    if (gpu_preset == "adreno750")       return {"Qualcomm", "Adreno (TM) 750", "Adreno (TM) 750", 0x5143};
    if (gpu_preset == "adreno740")       return {"Qualcomm", "Adreno (TM) 740", "Adreno (TM) 740", 0x5143};
    if (gpu_preset == "immortalis_g925") return {"ARM", "Immortalis-G925", "Immortalis-G925", 0x13B5};
    if (gpu_preset == "immortalis_g720") return {"ARM", "Immortalis-G720", "Immortalis-G720", 0x13B5};
    if (gpu_preset == "maleoon920")      return {"Hisilicon", "Maleoon 920", "Maleoon 920", 0x19E5};
    if (gpu_preset == "xclipse940")      return {"Samsung", "Samsung Xclipse 940", "Samsung Xclipse 940", 0x144D};
    return {nullptr, nullptr, nullptr, 0};
}

}  // namespace rog::spoof

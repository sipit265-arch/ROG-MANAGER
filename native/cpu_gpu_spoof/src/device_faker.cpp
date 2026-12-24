#include "device_faker.hpp"

#include <cstdio>
#include <string>

namespace rog::faker {

namespace {
std::string trim(const std::string& s) {
    size_t start = 0;
    while (start < s.size() && (s[start] == ' ' || s[start] == '\t' || s[start] == '\r' || s[start] == '\n')) {
        ++start;
    }
    size_t end = s.size();
    while (end > start && (s[end - 1] == ' ' || s[end - 1] == '\t' || s[end - 1] == '\r' || s[end - 1] == '\n')) {
        --end;
    }
    return s.substr(start, end - start);
}

std::string unquote_toml_string(const std::string& raw) {
    std::string s = trim(raw);
    if (s.size() >= 2 && s.front() == '"' && s.back() == '"') {
        std::string out;
        out.reserve(s.size() - 2);
        for (size_t i = 1; i + 1 < s.size(); ++i) {
            if (s[i] == '\\' && i + 2 < s.size()) {
                ++i;
                out.push_back(s[i]);
            } else {
                out.push_back(s[i]);
            }
        }
        return out;
    }
    if (s.size() >= 2 && s.front() == '\'' && s.back() == '\'') {
        return s.substr(1, s.size() - 2);
    }
    return s;
}

std::string base_package_name(const std::string& pkg) {
    auto at = pkg.find('@');
    if (at != std::string::npos) return pkg.substr(0, at);
    return pkg;
}

bool parse_kv(const std::string& line, std::string& key, std::string& val) {
    auto eq = line.find('=');
    if (eq == std::string::npos) return false;
    key = trim(line.substr(0, eq));
    val = unquote_toml_string(line.substr(eq + 1));
    return !key.empty();
}

void assign_field(DeviceFakerConfig& cfg, const std::string& key, const std::string& val) {
    if (key == "package") cfg.package_name = base_package_name(val);
    else if (key == "manufacturer") cfg.manufacturer = val;
    else if (key == "brand") cfg.brand = val;
    else if (key == "marketname" || key == "market_name") cfg.market_name = val;
    else if (key == "model") cfg.model = val;
    else if (key == "device") cfg.device = val;
    else if (key == "product") cfg.product = val;
    else if (key == "fingerprint") cfg.fingerprint = val;
    else if (key == "build_id") cfg.build_id = val;
}
}  // namespace

bool load_device_faker_for_package(const std::string& package_name,
                                   DeviceFakerConfig& out_cfg,
                                   const char* config_path) {
    if (package_name.empty() || !config_path) return false;
    FILE* fp = std::fopen(config_path, "r");
    if (!fp) return false;

    const std::string target = base_package_name(package_name);
    bool in_apps = false;
    DeviceFakerConfig cur{};
    DeviceFakerConfig matched{};
    bool found = false;

    auto flush = [&]() {
        if (in_apps && !cur.package_name.empty() && cur.package_name == target) {
            cur.enabled = true;
            matched = cur;
            found = true;
        }
        cur = DeviceFakerConfig{};
    };

    char buf[1024];
    while (std::fgets(buf, sizeof(buf), fp)) {
        std::string line = trim(buf);
        if (line.empty() || line[0] == '#') continue;
        if (line.front() == '[') {
            flush();
            if (found) break;
            in_apps = (line == "[[apps]]");
            continue;
        }
        if (!in_apps) continue;
        std::string key, val;
        if (parse_kv(line, key, val)) {
            assign_field(cur, key, val);
        }
    }
    if (!found) flush();
    std::fclose(fp);

    if (found && matched.has_any_override()) {
        out_cfg = matched;
        return true;
    }
    return false;
}

}  // namespace rog::faker

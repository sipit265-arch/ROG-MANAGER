#pragma once

#include <string>

namespace rog::spoof {

// Bind-mounts a prepared synthetic /proc/cpuinfo template inside the target app's
// mount namespace during preAppSpecialize (so it only affects that app process).
// Returns true on success.
bool mount_cpuinfo_override(const std::string& cpu_preset);

}  // namespace rog::spoof

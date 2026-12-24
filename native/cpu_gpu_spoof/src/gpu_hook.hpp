#pragma once

#include "config.hpp"

namespace rog::spoof {

void set_active_spoof_config(const AppSpoofConfig& cfg);
void* get_hook_glGetString();
void* get_hook_eglGetProcAddress();
void* get_hook_vkGetPhysicalDeviceProperties();
void* get_hook_sys_prop_get();
void* get_hook_sys_prop_read_callback();
void** get_orig_glGetString_slot();
void** get_orig_eglGetProcAddress_slot();
void** get_orig_vkGetPhysicalDeviceProperties_slot();
void** get_orig_sys_prop_get_slot();
void** get_orig_sys_prop_read_callback_slot();

}  // namespace rog::spoof

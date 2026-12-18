#!/system/bin/sh
# Kynos88 - KernelSU / Magisk installer hook for ROG Manager AIO (Beta 1.0)
SKIPUNZIP=0

ui_print "*********************************************"
ui_print "  ROG Manager AIO (KernelSU) - ROG MANAGER Beta 1.0      "
ui_print "*********************************************"

ARCH=$(getprop ro.product.cpu.abi)
case "$ARCH" in
  arm64-v8a*)
    ui_print "- Arsitektur terdeteksi: $ARCH"
    ;;
  *)
    abort "! Arsitektur tidak didukung ($ARCH). Modul ini khusus arm64-v8a."
    ;;
esac

ULTIMATUM_MOD="${ROG_ULTIMATUM_MODULE_DIR:-/data/adb/modules/ultimatum_engine}"
if [ -d "$ULTIMATUM_MOD" ] && [ ! -f "$ULTIMATUM_MOD/disable" ] && [ ! -f "$ULTIMATUM_MOD/remove" ]; then
  abort "! THE NEXT ULTIMATUM aktif. Kedua modul mengelola governor CPU/GPU; nonaktifkan Ultimatum lalu reboot sebelum memasang ROG Manager AIO."
fi

ui_print "- Mengatur hak akses dan konteks SELinux..."
set_perm_recursive "$MODPATH" 0 0 0755 0644

[ -f "$MODPATH/zygisk/arm64-v8a.so" ] && set_perm "$MODPATH/zygisk/arm64-v8a.so" 0 0 0644

for sh_file in   "$MODPATH/customize.sh"   "$MODPATH/service.sh"   "$MODPATH/uninstall.sh"   "$MODPATH"/payload/fc/*.sh   "$MODPATH"/payload/rog/*.sh; do
  [ -f "$sh_file" ] && set_perm "$sh_file" 0 0 0755
done

ui_print "- Instalasi selesai. Reboot perangkat untuk mengaktifkan modul."

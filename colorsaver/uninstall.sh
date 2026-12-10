#!/system/bin/sh
# Puts back every value ColorOS Battery Saver changed.
D=/data/adb/colorsaver
ORIG=$D/orig
if [ -f $ORIG ]; then
  while IFS= read -r line; do
    key=${line%%=*}; val=${line#*=}
    kind=${key%%:*}; name=${key#*:}
    case $kind in
      global) if [ "$val" = null ] || [ -z "$val" ]; then settings delete global "$name"; else settings put global "$name" "$val"; fi ;;
      doze)   if [ "$val" = null ] || [ -z "$val" ]; then device_config delete device_idle "$name"; else device_config put device_idle "$name" "$val"; fi ;;
      prop)   if [ -z "$val" ]; then resetprop -p --delete "$name" 2>/dev/null; else resetprop "$name" "$val" 2>/dev/null || setprop "$name" "$val"; fi ;;
      cpuset) echo "$val" > /dev/cpuset/$name/cpus 2>/dev/null ;;
    esac
  done < $ORIG
fi
if [ -f $D/whitelist_added ]; then
  while read -r p; do [ -n "$p" ] && cmd deviceidle whitelist -$p >/dev/null 2>&1; done < $D/whitelist_added
fi
rm -rf $D

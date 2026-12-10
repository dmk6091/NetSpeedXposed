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
# heat caps: GPU and charging back to normal, CPU back to the ROM's own limits
[ -f $D/heat_base ] && while read -r p v; do [ -n "$v" ] && echo $v > $p/scaling_max_freq 2>/dev/null; done < $D/heat_base
echo 0 > /sys/class/kgsl/kgsl-3d0/max_pwrlevel 2>/dev/null
echo 0 > /sys/class/power_supply/battery/charge_control_limit 2>/dev/null
rm -rf $D

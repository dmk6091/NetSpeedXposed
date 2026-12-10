#!/system/bin/sh
# Action button: shows what is applied right now.
D=/data/adb/colorsaver
echo "ColorOS Battery Saver"
echo ""
[ -f $D/state ] && echo "Applied: $(cat $D/state)" || echo "Not applied yet (wait about a minute after boot)"
echo ""
echo "Deep sleep:"
for k in inactive_to sensing_to locating_to motion_inactive_to idle_after_inactive_to; do
  echo "  $k = $(device_config get device_idle $k)"
done
echo "  now: $(dumpsys deviceidle | grep -m1 'mState=' | sed 's/^ *//')"
echo ""
echo "Always allowed in deep sleep (added by this module):"
[ -s $D/whitelist_added ] && sed 's/^/  /' $D/whitelist_added || echo "  (already allowed by ColorOS)"
echo ""
echo "Scanning while off: Wi-Fi $(settings get global wifi_scan_always_enabled), Bluetooth $(settings get global ble_scan_always_enabled)  (0 = off)"
echo ""
echo "CPU cores for background apps:"
for g in background system-background top-app; do
  [ -f /dev/cpuset/$g/cpus ] && echo "  $g: $(cat /dev/cpuset/$g/cpus)"
done
echo ""
echo "Last log lines:"
tail -n 5 $D/log.txt 2>/dev/null | sed 's/^/  /'

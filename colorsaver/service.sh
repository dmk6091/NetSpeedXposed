#!/system/bin/sh
# ColorOS Battery Saver: applied once per boot, then a light loop keeps the background
# CPU limit in place (ColorOS can rewrite cpusets). Every value it changes is saved first in
# $D/orig so uninstall.sh can put it back exactly.
MODDIR=${0%/*}
D=/data/adb/colorsaver
ORIG=$D/orig
LOG=$D/log.txt
mkdir -p $D
log() { echo "$(date '+%m-%d %H:%M:%S') $*" >> $LOG; }
[ -f $LOG ] && [ $(wc -c < $LOG) -gt 65536 ] && : > $LOG

until [ "$(getprop sys.boot_completed)" = 1 ]; do sleep 5; done
sleep 40
log "boot: applying"

# remember the first value we ever saw for a key (so a reboot doesn't save our own value)
save() { grep -q "^$1=" $ORIG 2>/dev/null || echo "$1=$2" >> $ORIG; }
gset() { save "global:$1" "$(settings get global $1)"; settings put global $1 "$2"; }
pset() { save "prop:$1" "$(getprop $1)"; resetprop -n "$1" "$2" 2>/dev/null || setprop "$1" "$2"; }

# 1. Faster deep sleep (Doze). Motion check is kept, so it does not go into deep sleep while
#    you are moving (riding); the location fix step is skipped because it costs GPS power.
for kv in light_after_inactive_to=30000 inactive_to=120000 sensing_to=30000 locating_to=0 \
          motion_inactive_to=300000 idle_after_inactive_to=0 idle_pending_to=60000; do
  k=${kv%%=*}; v=${kv#*=}
  save "doze:$k" "$(device_config get device_idle $k)"
  device_config put device_idle $k $v
done
# Phone and SMS always get through
# Only apps that were not already allowed are added (and remembered, so uninstall removes just those)
add_wl() { [ -n "$1" ] || return; grep -qx "$1" $D/whitelist_added 2>/dev/null && return
  if ! cmd deviceidle whitelist | grep -q ",$1,"; then
    cmd deviceidle whitelist +$1 >/dev/null 2>&1 && echo "$1" >> $D/whitelist_added; fi; }
for p in com.android.phone com.android.server.telecom \
         "$(telecom get-default-dialer 2>/dev/null)" \
         "$(settings get secure sms_default_application)"; do
  case "$p" in ""|null|*" "*) ;; *) add_wl "$p" ;; esac
done

# 2. Less background logging (debug logs only; crash logs and the normal log stay)
gset wifi_verbose_logging_enabled 0
cmd wifi set-verbose-logging disabled >/dev/null 2>&1
gset activity_starts_logging_enabled 0
gset foreground_service_starts_logging_enabled 0
gset autofill_logging_level 0
gset looper_stats "enabled=false"
gset binder_calls_stats "enabled=false"
for p in persist.vendor.ims.disableDebugLogs persist.vendor.ims.disableADBLogs \
         persist.vendor.ims.disableIMSLogs persist.vendor.ims.disableQXDMLogs \
         persist.ims.disableDebugLogs persist.ims.disableADBLogs persist.ims.disableIMSLogs \
         persist.ims.disableQXDMLogs; do
  [ -n "$(getprop $p)" ] && pset $p 1
done

# 3. No Bluetooth scanning while Bluetooth is off. Wi-Fi scanning stays as ColorOS set it:
#    turning it off made location jump by hundreds of metres (v1.0).
gset ble_scan_always_enabled 0

# 4. Background apps on the small CPU cores (slowest cluster = lowest top speed).
#    Only "background" (apps you are not using); "system-background" holds system services
#    and limiting it made the phone feel sluggish (v1.0), so it is left alone.
small=""; best=999999999
for pol in /sys/devices/system/cpu/cpufreq/policy*; do
  m=$(cat $pol/cpuinfo_max_freq 2>/dev/null) || continue
  [ "$m" -lt "$best" ] && { best=$m; small=$(cat $pol/related_cpus | tr ' ' ','); }
done
small=$(echo "$small" | sed 's/,$//')
CS=/dev/cpuset
for g in background; do
  [ -f $CS/$g/cpus ] && save "cpuset:$g" "$(cat $CS/$g/cpus)"
done
log "small cores: $small"

# 5. Heat caps while riding / charging in the heat (own loop, see heat.sh)
sh $MODDIR/heat.sh &

applied() { echo "$(date '+%m-%d %H:%M') small=$small" > $D/state; }
applied
log "applied"

# keep the cpuset (ColorOS performance services can rewrite it); one read per group per minute
[ -n "$small" ] || exit 0
while true; do
  for g in background; do
    f=$CS/$g/cpus
    [ -f $f ] || continue
    cur=$(cat $f)
    if [ "$cur" != "$small" ] && [ "$cur" != "$(echo $small | tr ',' '-')" ]; then
      echo "$small" > $f 2>/dev/null && [ "$(cat $f)" != "$cur" ] && log "$g: $cur -> $(cat $f)"
    fi
  done
  sleep 60
done

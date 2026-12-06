#!/usr/bin/env bash
# Drives Convoy on an emulator or phone over adb, for checking real behaviour end to end.
#
#   source tools/device.sh            # then, e.g.:
#   use emulator-5554                 # pick the device the helpers act on
#   install Convoy.apk && grant_all
#   launch; tap_id create_group; shot build/device/a_created.png
#   gps 18.5204 73.8567 [speed_m_s]   # move the device (emulators only)
#   logs                              # Convoy's log lines (alerts fired, ride start/end, errors)
#
# Elements are found by their Compose test tags (exposed as resource ids) or by visible text.

ADB="${ADB:-$HOME/android-dev/sdk/platform-tools/adb}"
# Git Bash on Windows would otherwise turn device paths like /sdcard/x into C:/Program Files/Git/sdcard/x.
export MSYS_NO_PATHCONV=1
PKG=app.convoy
DEV="${DEV:-}"

use() { DEV="$1"; }
a() { "$ADB" -s "$DEV" "$@"; }

wait_boot() {
  a wait-for-device
  a shell 'while [ "$(getprop sys.boot_completed)" != "1" ]; do sleep 1; done'
}

install() { a install -r -g "$1" >/dev/null && echo "installed on $DEV"; }

# Everything a rider would allow by hand: location, notifications, overlay, no battery limits.
grant_all() {
  for p in ACCESS_FINE_LOCATION ACCESS_COARSE_LOCATION POST_NOTIFICATIONS; do
    a shell pm grant "$PKG" "android.permission.$p" 2>/dev/null
  done
  a shell appops set "$PKG" SYSTEM_ALERT_WINDOW allow
  a shell dumpsys deviceidle whitelist +"$PKG" >/dev/null
}

launch() { a shell monkey -p "$PKG" -c android.intent.category.LAUNCHER 1 >/dev/null 2>&1; }
stop_app() { a shell am force-stop "$PKG"; }
clear_data() { a shell pm clear "$PKG" >/dev/null; }

# Current screen's UI tree (accessibility view), one node per line.
ui() {
  a shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1
  a exec-out cat /sdcard/ui.xml | sed 's/></>\n</g'
}

# Centre of the first node matching an attribute, as "x y".
_center() {
  ui | grep -m1 -E "$1" | grep -oE 'bounds="\[[0-9]+,[0-9]+\]\[[0-9]+,[0-9]+\]"' |
    sed -E 's/bounds="\[([0-9]+),([0-9]+)\]\[([0-9]+),([0-9]+)\]"/\1 \2 \3 \4/' |
    awk '{ printf "%d %d", ($1+$3)/2, ($2+$4)/2 }'
}

tap_id() { local c; c=$(_center "resource-id=\"$1\""); [ -n "$c" ] || { echo "no element with tag '$1'"; return 1; }; a shell input tap $c; }
tap_text() { local c; c=$(_center "text=\"$1\""); [ -n "$c" ] || { echo "no element with text '$1'"; return 1; }; a shell input tap $c; }
has_text() { ui | grep -q -E "text=\"[^\"]*$1"; }
text_of() { ui | grep -m1 "resource-id=\"$1\"" -A20 | grep -oE 'text="[^"]+"' | head -3; }
type_text() { a shell input text "$(echo "$1" | sed 's/ /%s/g')"; }
back() { a shell input keyevent KEYCODE_BACK; }
home() { a shell input keyevent KEYCODE_HOME; }

shot() { mkdir -p "$(dirname "$1")"; a exec-out screencap -p > "$1" && echo "$1"; }

# Fake GPS position (emulators only): lat lng [speed m/s]. Speed is sent in knots.
gps() {
  local knots; knots=$(awk -v s="${3:-0}" 'BEGIN { printf "%.1f", s * 1.94384 }')
  a emu geo fix "$2" "$1" 550 12 "$knots" >/dev/null
}

logs() { a logcat -d -s Convoy:I AndroidRuntime:E; }
clear_logs() { a logcat -c; }
crashes() { a logcat -d -b crash; }

# Frames drawn since the last reset: a screen that keeps redrawing while untouched burns battery.
frames_reset() { a shell dumpsys gfxinfo "$PKG" reset >/dev/null; }
frames() { a shell dumpsys gfxinfo "$PKG" | grep -m1 'Total frames rendered'; }

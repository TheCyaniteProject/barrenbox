#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
sdk_root="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-$HOME/Android/Sdk}}"
adb_bin="$sdk_root/platform-tools/adb"
emulator_bin="$sdk_root/emulator/emulator"
if [[ ! -x "$adb_bin" ]]; then
  echo 'Android SDK not found. Install Android Studio and set ANDROID_HOME. See README.md.' >&2
  exit 1
fi
if ! "$adb_bin" devices | awk 'NR>1 && $2=="device" {found=1} END {exit !found}'; then
  if [[ ! -x "$emulator_bin" ]]; then echo 'Install Android Emulator in Android Studio SDK Manager.' >&2; exit 1; fi
  avd_name="${BARRENBOX_AVD:-$("$emulator_bin" -list-avds | head -n 1)}"
  if [[ -z "$avd_name" ]]; then echo 'Create a phone in Android Studio Device Manager first. See README.md.' >&2; exit 1; fi
  "$emulator_bin" -avd "$avd_name" > /tmp/barrenbox-emulator.log 2>&1 &
  echo "Starting $avd_name (log: /tmp/barrenbox-emulator.log)…"
fi
timeout 120 "$adb_bin" wait-for-device || { echo 'No device connected within 120 seconds. Check /tmp/barrenbox-emulator.log.' >&2; exit 1; }
for ((i=0; i<180; i++)); do
  if [[ "$("$adb_bin" shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')" == 1 ]]; then break; fi
  if ((i==179)); then echo 'Emulator boot timed out.' >&2; exit 1; fi
  sleep 2
done
(cd android && ANDROID_HOME="$sdk_root" ./gradlew assembleDebug)
"$adb_bin" install -r android/app/build/outputs/apk/debug/app-debug.apk
"$adb_bin" push examples/scratchpad.html /sdcard/Download/scratchpad.html
"$adb_bin" shell am start -n dev.barrenbox/.MainActivity
echo 'Barrenbox is running. Tap Import HTML and choose Downloads → scratchpad.html.'

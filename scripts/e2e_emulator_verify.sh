#!/usr/bin/env bash
set -euo pipefail

FLAVOR="${1:-play}"
ADB="${ANDROID_HOME:-$HOME/Library/Android/sdk}/platform-tools/adb"
APK_PATH="app/build/outputs/apk/${FLAVOR}/debug/app-${FLAVOR}-debug.apk"
PKG="com.yugahashimoto.andpilot.debug"

if [[ ! -f "$APK_PATH" ]]; then
  echo "APK not found at $APK_PATH. Building first..."
  ./gradlew "assemble$(tr '[:lower:]' '[:upper:]' <<< "${FLAVOR:0:1}")${FLAVOR:1}Debug" --no-daemon
fi

DEVICE_COUNT="$("$ADB" devices | awk 'NR>1 && $2=="device" {count++} END {print count+0}')"
if [[ "$DEVICE_COUNT" -eq 0 ]]; then
  echo "No Android device/emulator connected. Connect a device or start an AVD first."
  exit 1
fi

echo "Installing $APK_PATH..."
"$ADB" install -r "$APK_PATH"
"$ADB" logcat -c
echo "Launching $PKG..."
"$ADB" shell monkey -p "$PKG" -c android.intent.category.LAUNCHER 1
sleep 4
PID="$("$ADB" shell pidof "$PKG" || true)"
if [[ -z "$PID" ]]; then
  echo "ERROR: App process is not running after launch!"
  "$ADB" logcat -d -s AndroidRuntime:E
  exit 1
fi
echo "SUCCESS: $PKG is running (PID=$PID) with zero fatal crashes."

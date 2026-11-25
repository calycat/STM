#!/usr/bin/env bash
#
# Build + install + launch STM on one specific device.
#
# Usage:
#   scripts/run.sh                 # auto-pick if exactly one device is connected
#   scripts/run.sh 29201FDH300G1L  # target a device by serial
#   scripts/run.sh --list          # list connected devices and exit
set -euo pipefail

export JAVA_HOME="${JAVA_HOME:-/usr/local/opt/openjdk@17}"
export ANDROID_HOME="${ANDROID_HOME:-/usr/local/share/android-commandlinetools}"
export PATH="$ANDROID_HOME/platform-tools:$PATH"

APP_ID="com.soundsthatmatter.stm"
PROJECT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$PROJECT_DIR"

devices() { adb devices | awk 'NR>1 && $2=="device"{print $1}'; }

if [[ "${1:-}" == "--list" ]]; then
  for s in $(devices); do
    echo "  $s  $(adb -s "$s" shell getprop ro.product.model 2>/dev/null | tr -d '\r')"
  done
  exit 0
fi

SERIAL="${1:-}"
if [[ -z "$SERIAL" ]]; then
  ALL=($(devices))
  if [[ ${#ALL[@]} -eq 0 ]]; then
    echo "No devices connected. Plug in a phone with USB debugging on." >&2
    exit 1
  elif [[ ${#ALL[@]} -gt 1 ]]; then
    echo "Multiple devices connected — pass a serial:" >&2
    "$0" --list >&2
    exit 1
  fi
  SERIAL="${ALL[0]}"
fi

echo "==> Building debug APK"
./gradlew assembleDebug --console=plain

echo "==> Installing on $SERIAL"
adb -s "$SERIAL" install -r app/build/outputs/apk/debug/app-debug.apk

echo "==> Launching"
adb -s "$SERIAL" shell am start -n "$APP_ID/.MainActivity" >/dev/null
echo "==> Done. Running on $SERIAL"

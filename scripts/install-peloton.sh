#!/usr/bin/env bash
set -euo pipefail

# One-Click Peloton Installer for CycleStudio (macOS / Linux)
# Installs the APK and grants all required Peloton permissions cleanly (zero /system changes).

echo "========================================================"
echo "        CycleStudio — Peloton Bike Installer"
echo "========================================================"
echo ""

SCRIPT_DIR="$(cd "$(dirname "$0")" && pwd)"
ROOT_DIR="$(cd "$SCRIPT_DIR/.." && pwd)"

# 1. Locate adb
ADB_BIN="$(command -v adb || true)"
if [ -z "$ADB_BIN" ] && [ -x "$HOME/Library/Android/sdk/platform-tools/adb" ]; then
  ADB_BIN="$HOME/Library/Android/sdk/platform-tools/adb"
fi
if [ -z "$ADB_BIN" ] && [ -x "/opt/homebrew/bin/adb" ]; then
  ADB_BIN="/opt/homebrew/bin/adb"
fi
if [ -z "$ADB_BIN" ]; then
  echo "ERROR: 'adb' (Android Platform Tools) is not installed."
  echo "On macOS, install it with:  brew install android-platform-tools"
  echo "Or download from: https://developer.android.com/tools/releases/platform-tools"
  exit 1
fi

# 2. Locate APK (CLI arg -> local CycleStudio*.apk -> release build -> download URL)
APK_FILE="${1:-}"
if [ -z "$APK_FILE" ]; then
  for candidate in \
    "$SCRIPT_DIR/CycleStudio-latest.apk" \
    "$ROOT_DIR/CycleStudio-latest.apk" \
    "$ROOT_DIR/cyclestudio/app/build/outputs/apk/release/app-release.apk" \
    "$ROOT_DIR/cyclestudio/app/build/outputs/apk/debug/app-debug.apk"
  do
    if [ -f "$candidate" ]; then
      APK_FILE="$candidate"
      break
    fi
  done
fi

TMP_APK=""
cleanup() { [ -n "$TMP_APK" ] && rm -f "$TMP_APK" || true; }
trap cleanup EXIT

if [ -z "$APK_FILE" ]; then
  URL="${CYCLESTUDIO_APK_URL:-}"
  if [ -z "$URL" ]; then
    echo "No local CycleStudio APK found."
    read -r -p "Paste the CycleStudio APK download link (or path to .apk file): " INPUT_SRC
    INPUT_SRC="${INPUT_SRC//\"/}"
    if [ -f "$INPUT_SRC" ]; then
      APK_FILE="$INPUT_SRC"
    else
      URL="$INPUT_SRC"
    fi
  fi
  if [ -z "$APK_FILE" ]; then
    if [ -z "$URL" ]; then
      echo "ERROR: No APK file or URL provided."
      exit 1
    fi
    TMP_APK="$(mktemp /tmp/CycleStudio-XXXXXX.apk)"
    echo "Downloading CycleStudio APK..."
    curl -fL "$URL" -o "$TMP_APK"
    APK_FILE="$TMP_APK"
  fi
fi

echo "Using APK: $APK_FILE"
echo ""

# 3. Connect to Peloton Bike (USB or Wireless ADB)
"$ADB_BIN" start-server >/dev/null 2>&1 || true
CONNECTED="$("$ADB_BIN" devices | awk 'NR>1 && $2=="device" {print $1}' | head -n1)"

if [ -z "$CONNECTED" ]; then
  echo "No Peloton detected over USB yet."
  echo "  • Plug in a USB cable (and tap 'Allow USB debugging' on the Peloton screen), OR"
  echo "  • Enter your Peloton's Wireless Debugging address (e.g. 192.168.1.120:38421)"
  echo ""
  read -r -p "Press ENTER after plugging in USB, or type IP:PORT for Wi-Fi ADB: " TARGET
  if [ -n "$TARGET" ]; then
    "$ADB_BIN" connect "$TARGET"
    CONNECTED="$TARGET"
  else
    CONNECTED="$("$ADB_BIN" devices | awk 'NR>1 && $2=="device" {print $1}' | head -n1)"
  fi
fi

if [ -z "$CONNECTED" ]; then
  echo "ERROR: Could not find an authorized Peloton device."
  echo "Check that USB Debugging is ON and tap 'Always allow from this computer' on the Peloton."
  exit 1
fi

echo "Connected to Peloton: $CONNECTED"
echo ""

# 4. Install APK
echo "==> Installing CycleStudio..."
"$ADB_BIN" -s "$CONNECTED" install -r "$APK_FILE"

# 5. Grant permissions (never modifies /system)
echo "==> Configuring permissions (Overlay HUD, Brightness, Camera, Bluetooth, OTA Updates, Back Nav)..."
"$ADB_BIN" -s "$CONNECTED" shell appops set com.cyclestudio.app SYSTEM_ALERT_WINDOW allow || true
"$ADB_BIN" -s "$CONNECTED" shell appops set com.cyclestudio.app WRITE_SETTINGS allow || true
"$ADB_BIN" -s "$CONNECTED" shell appops set com.cyclestudio.app REQUEST_INSTALL_PACKAGES allow || true
"$ADB_BIN" -s "$CONNECTED" shell pm grant com.cyclestudio.app android.permission.CAMERA || true
"$ADB_BIN" -s "$CONNECTED" shell pm grant com.cyclestudio.app android.permission.ACCESS_FINE_LOCATION || true
"$ADB_BIN" -s "$CONNECTED" shell settings put secure enabled_accessibility_services com.cyclestudio.app/com.cyclestudio.app.service.CycleNavAccessibilityService || true
"$ADB_BIN" -s "$CONNECTED" shell settings put secure accessibility_enabled 1 || true

# 6. Optional: Set CycleStudio as default Home launcher
echo ""
read -r -p "Set CycleStudio as the Peloton's default Home screen (reversible anytime)? [Y/n]: " SET_HOME
SET_HOME="${SET_HOME:-Y}"
if [[ "$SET_HOME" =~ ^[Yy]$ ]]; then
  "$ADB_BIN" -s "$CONNECTED" shell cmd package set-home-activity com.cyclestudio.app/.MainActivity || true
  echo "Set CycleStudio as Home launcher!"
fi

# 7. Launch!
echo "==> Launching CycleStudio..."
"$ADB_BIN" -s "$CONNECTED" shell am start -n com.cyclestudio.app/.MainActivity

echo ""
echo "========================================================"
echo "  ALL DONE! CycleStudio is now running on your Peloton."
echo "  • Tap 'Manage / Edit Profiles' to add your family."
echo "  • Future updates install in 1 tap right on the screen"
echo "    under Apps & HUD -> Check for Updates!"
echo "========================================================"

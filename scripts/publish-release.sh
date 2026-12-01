#!/usr/bin/env bash
set -euo pipefail

# Builds a signed CycleStudio release APK, generates latest.json with SHA-256,
# copies both into a static release host (e.g. Cloudflare Workers assets), and deploys!
#
# Configure via environment variables or gitignored cyclestudio/release.env:
#   RELEASE_SITE_DIR=/path/to/cloudflare-worker-app
#   RELEASE_BASE_URL=https://your-domain.com/releases

ROOT_DIR="$(cd "$(dirname "$0")/.." && pwd)"
APP_DIR="$ROOT_DIR/cyclestudio"
NOTES="${1:-Bug fixes and improvements}"

if [ -f "$APP_DIR/release.env" ]; then
  # shellcheck disable=SC1091
  source "$APP_DIR/release.env"
fi

if [ -z "${RELEASE_SITE_DIR:-}" ] || [ -z "${RELEASE_BASE_URL:-}" ]; then
  echo "ERROR: Set RELEASE_SITE_DIR and RELEASE_BASE_URL (or create cyclestudio/release.env)."
  exit 1
fi

if [ ! -f "$APP_DIR/keystore.properties" ]; then
  echo "ERROR: Missing $APP_DIR/keystore.properties — cannot sign OTA release."
  exit 1
fi

export JAVA_HOME="${JAVA_HOME:-/opt/homebrew/opt/openjdk@17/libexec/openjdk.jdk/Contents/Home}"
export ANDROID_HOME="${ANDROID_HOME:-$HOME/Library/Android/sdk}"
export PATH="$JAVA_HOME/bin:$PATH"

FEED_URL="${RELEASE_BASE_URL%/}/latest.json"
APK_PUBLIC_URL="${RELEASE_BASE_URL%/}/CycleStudio-latest.apk"

echo "==> Building signed CycleStudio release APK (feed: $FEED_URL)..."
cd "$APP_DIR"
./gradlew assembleRelease -PupdateFeedUrl="$FEED_URL"

APK_PATH="$APP_DIR/app/build/outputs/apk/release/app-release.apk"
if [ ! -f "$APK_PATH" ]; then
  echo "ERROR: Signed APK not found at $APK_PATH"
  exit 1
fi

VERSION_CODE="$(grep -E '^\s*versionCode\s*=' "$APP_DIR/app/build.gradle.kts" | head -n1 | sed -E 's/[^0-9]//g')"
VERSION_NAME="$(grep -E '^\s*versionName\s*=' "$APP_DIR/app/build.gradle.kts" | head -n1 | sed -E 's/.*"([^"]+)".*/\1/')"
SHA256="$(shasum -a 256 "$APK_PATH" | awk '{print $1}')"

OUT_DIR="$RELEASE_SITE_DIR/public/releases"
mkdir -p "$OUT_DIR"
cp "$APK_PATH" "$OUT_DIR/CycleStudio-latest.apk"

python3 - "$VERSION_CODE" "$VERSION_NAME" "$APK_PUBLIC_URL" "$SHA256" "$NOTES" "$OUT_DIR/latest.json" <<'PY'
import json, sys
vc, vn, url, sha, notes, out = sys.argv[1:7]
with open(out, "w", encoding="utf-8") as f:
    json.dump({
        "versionCode": int(vc),
        "versionName": vn,
        "apkUrl": url,
        "sha256": sha,
        "notes": notes,
    }, f, indent=2)
    f.write("\n")
PY

echo "==> Prepared release v$VERSION_NAME (code $VERSION_CODE, sha256=${SHA256:0:12}...)"
echo "==> Deploying release host ($RELEASE_SITE_DIR)..."
cd "$RELEASE_SITE_DIR"
CI=true ./node_modules/.bin/wrangler deploy

echo ""
echo "PUBLISHED! Family bikes can now tap 'Check for Updates' on-screen, or install directly from:"
echo "  $APK_PUBLIC_URL"
echo "  $FEED_URL"

#!/bin/bash
set -euo pipefail

sync_hash=0
for arg in "$@"; do
  case "$arg" in
    --sync-hash) sync_hash=1 ;;
    -h|--help)
      echo "Usage: scripts/build-release.sh [--sync-hash]"
      echo "Builds the signed Redmi TV launcher APK using local secrets from .local/ or env vars."
      exit 0
      ;;
    *) echo "Unknown argument: $arg" >&2; exit 2 ;;
  esac
done

root="$(cd "$(dirname "$0")/.." && pwd)"
cd "$root"

D="${CLEANYOUTV_BUILD_DIR:-$HOME/Projects/mac-control/.state/cleanyourtv-build}"
SIGNING_ENV="${CLEANYOUTV_SIGNING_ENV:-$D/../cleanyourtv-trial/signing/trial.env}"
export JAVA_HOME="${JAVA_HOME:-$D/jdk/jdk-17.0.16+8/Contents/Home}"
export ANDROID_HOME="${ANDROID_HOME:-$D/sdk}"
export GRADLE_USER_HOME="${GRADLE_USER_HOME:-$D/gradle-home}"
export ANDROID_USER_HOME="${ANDROID_USER_HOME:-$D/android-user-home}"

test -f .local/res/values/personal.xml
set -a
# shellcheck source=/dev/null
source "$SIGNING_ENV"
set +a
test -r "$CLEANYOUTV_KEYSTORE"

"$D/gradle/gradle-8.9/bin/gradle" -p launcher --no-daemon --offline --max-workers=3 \
  -PlocalSigning=true -PlocalResources=true -PlauncherApplicationId=com.thunderstone.idun.dev assembleRelease

apk="launcher/app/build/outputs/apk/release/app-release.apk"
tools="$ANDROID_HOME/build-tools/34.0.0"
old="$D/work/launcher/app/build/outputs/apk/release/app-release.apk"
cert() { "$tools/apksigner" verify --print-certs "$1" | grep 'certificate SHA-256 digest:'; }
test "$(cert "$old")" = "$(cert "$apk")"
"$tools/aapt" dump badging "$apk" | grep "^package: name='com.thunderstone.idun.dev' " >/dev/null
shasum -a 256 "$apk"

if [[ "$sync_hash" -eq 1 ]]; then
  sync_script="$root/../mac-control/scripts/sync-tv-hash.py"
  python3 "$sync_script" "$root/$apk"
fi

#!/usr/bin/env bash
# Builds a signed release APK + AAB into builds/.
#   ./build-release.sh                       # loads https://aqstr.com
#   ./build-release.sh https://staging.aqstr.com
set -euo pipefail
cd "$(dirname "$0")"

export ANDROID_HOME="${ANDROID_HOME:-$HOME/Library/Android/sdk}"
BASE_URL="${1:-https://aqstr.com}"

if [[ ! -f keystore.properties ]]; then
  echo "❌ keystore.properties not found. Refusing to build a release signed with the DEBUG key."
  echo "   See README.md → Signing."
  exit 1
fi

./gradlew clean testDebugUnitTest assembleRelease bundleRelease -Paqstr.baseUrl="$BASE_URL"

VERSION=$(sed -n 's/.*versionName = "\(.*\)".*/\1/p' app/build.gradle.kts)
mkdir -p builds
cp app/build/outputs/apk/release/app-release.apk "builds/aqstr-v${VERSION}.apk"
cp app/build/outputs/bundle/release/app-release.aab "builds/aqstr-v${VERSION}.aab"
echo
echo "✅ builds/aqstr-v${VERSION}.apk  (sideload / GitHub release / Zapstore)"
echo "✅ builds/aqstr-v${VERSION}.aab  (Google Play)"

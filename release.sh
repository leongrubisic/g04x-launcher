#!/usr/bin/env bash
# Builds the APK and publishes it as a GitHub Release – the clock fetches it via ⚙ Settings → System → Check for updates.
# Bump the version in AndroidManifest.xml (versionCode + versionName) first. Needs gh and hodiny.keystore.
set -euo pipefail
cd "$(dirname "$0")"
VER=$(grep -o 'versionName="[^"]*"' AndroidManifest.xml | cut -d'"' -f2)
NOTES=${1:-""}
./build.sh
cp Hodiny.apk "Hodiny-$VER.apk"
gh release create "v$VER" "Hodiny-$VER.apk" --title "Hodiny $VER" --notes "$NOTES"
rm "Hodiny-$VER.apk"

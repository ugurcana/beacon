#!/usr/bin/env bash
# Local signed test build of the Android app, for iterating without GitHub.
#
#   scripts/android-dev-build.sh <keystore-dir> <out-dir>
#
# Builds the release variant in Docker (no JDK/SDK needed on the host), signs
# it with <keystore-dir>/beacon-release.jks - the release key, so it installs
# over and under the published APKs - and copies it to <out-dir>/beacon.apk.
# Each run takes the next dev build number (versionCode's last two digits,
# see android/app/build.gradle.kts), so the phone accepts it as an update.
set -euo pipefail
keys=$(cd "$1" && pwd)
out=$(mkdir -p "$2" && cd "$2" && pwd)
repo=$(cd "$(dirname "$0")/.." && pwd)
counter="$out/.dev-build"
version=$(python3 -c 'import json,sys;print(json.load(open(sys.argv[1]))["version"])' "$repo/package.json")
last=$(grep -s "^$version " "$counter" | cut -d' ' -f2 || true)
build=$(( ${last:-0} + 1 ))
[ "$build" -le 99 ] || { echo "99 dev builds of $version used; bump the version" >&2; exit 1; }
password=$(sed -n 's/^Keystore password = key password: //p' "$keys/README.txt")
alias=$(sed -n 's/^Alias: //p' "$keys/README.txt")

# Through a private env file, not -e: a password on the command line is
# readable by every process on the host for as long as docker runs.
env_file=$(mktemp)
trap 'rm -f "$env_file"' EXIT
chmod 600 "$env_file"
printf 'ANDROID_KEYSTORE_PASSWORD=%s\nANDROID_KEY_PASSWORD=%s\nANDROID_KEY_ALIAS=%s\n' \
  "$password" "$password" "$alias" > "$env_file"

docker run --rm --user "$(id -u):$(id -g)" -e HOME=/tmp -e GRADLE_USER_HOME=/tmp/gradle \
  -v beacon-android-gradle:/tmp/gradle --env-file "$env_file" \
  -e BEACON_DEV_BUILD="$build" -e ANDROID_KEYSTORE_PATH=/keys/beacon-release.jks \
  -v "$keys":/keys:ro -v "$repo":/repo -w /repo/android \
  ghcr.io/cirruslabs/android-sdk:35 ./gradlew --no-daemon -q assembleRelease

cp "$repo/android/app/build/outputs/apk/release/app-release.apk" "$out/beacon.apk"
{ grep -sv "^$version " "$counter" || true; echo "$version $build"; } > "$counter.tmp"
mv "$counter.tmp" "$counter"
echo "built $version-dev$build -> $out/beacon.apk"

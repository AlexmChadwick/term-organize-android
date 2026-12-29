#!/usr/bin/env bash
# Copyright (C) 2026 Term Organize contributors.
# SPDX-License-Identifier: AGPL-3.0-only
# Run from the repo root under the native build lock. No release credentials needed.
set -euo pipefail
umask 077
export LC_ALL=C
emulator=false
if [[ ${1:-} == --emulator ]]; then
    emulator=true
    shift
fi
sdk="${ANDROID_HOME:?Set ANDROID_HOME}/build-tools/36.0.0"
out=app/build/signing-test/outputs
apk="$out/apk/release/app-release.apk"
bundle="$out/bundle/release/app-release.aab"
gradle=(./gradlew --no-configuration-cache -PreleaseSmokeTest "$@")
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"; rm -f "$apk" "$bundle"' EXIT
unset ANDROID_KEYSTORE_PATH ANDROID_KEYSTORE_PASSWORD ANDROID_KEY_ALIAS ANDROID_KEY_PASSWORD

# A missing signing input must fail before packaging, even without the opt-in flag.
if ANDROID_KEY_ALIAS=check "${gradle[@]}" :app:assembleRelease --dry-run >"$tmp/partial.log" 2>&1; then
    echo "Partial release credentials were accepted" >&2
    exit 1
fi
grep -F 'Missing release signing variables' "$tmp/partial.log" || { cat "$tmp/partial.log"; exit 1; }

"${gradle[@]}" :app:assembleRelease
unsigned="$out/apk/release/app-release-unsigned.apk"
test -s "$unsigned"
if "$sdk/apksigner" verify "$unsigned" 2>"$tmp/unsigned.log"; then
    echo "Release APK unexpectedly signed without credentials" >&2
    exit 1
fi

# Use a throwaway PKCS12 in a private directory. Pass passwords only through the environment.
export ANDROID_KEYSTORE_PATH="$tmp/check.p12" ANDROID_KEY_ALIAS=check
ANDROID_KEYSTORE_PASSWORD=$(openssl rand -hex 32)
export ANDROID_KEYSTORE_PASSWORD ANDROID_KEY_PASSWORD="$ANDROID_KEYSTORE_PASSWORD"
keytool -genkeypair -noprompt -alias "$ANDROID_KEY_ALIAS" -keystore "$ANDROID_KEYSTORE_PATH" \
    -storetype PKCS12 -keyalg RSA -keysize 2048 -validity 365 -dname "CN=Disposable release test" \
    -storepass:env ANDROID_KEYSTORE_PASSWORD -keypass:env ANDROID_KEY_PASSWORD

"${gradle[@]}" -PrequireReleaseSigning :app:assembleRelease :app:validateReleaseBundle
tools/verify-signed-release.sh "$out"
echo "Verified unsigned release, R8 mapping, signed APK and signed bundle."

if "$emulator"; then
    unset ANDROID_KEYSTORE_PATH ANDROID_KEYSTORE_PASSWORD ANDROID_KEY_ALIAS ANDROID_KEY_PASSWORD
    tools/check-emulator.sh "$apk" "${gradle[@]}" :app:connectedDebugAndroidTest
fi

#!/usr/bin/env bash
# Copyright (C) 2026 Term Organize contributors.
# SPDX-License-Identifier: AGPL-3.0-only
# Run from the repo root with the same signing environment used for assembly.
set -euo pipefail
export LC_ALL=C
sdk="${ANDROID_HOME:?Set ANDROID_HOME}/build-tools/36.0.0"
out=${1:-app/build/outputs}
apk="$out/apk/release/app-release.apk"
bundle="$out/bundle/release/app-release.aab"
mapping="$out/mapping/release/mapping.txt"
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT

"$sdk/apksigner" verify --print-certs "$apk" >"$tmp/signer"
if grep -Fq 'CN=Android Debug' "$tmp/signer"; then
    echo "Refusing a debug certificate" >&2
    exit 1
fi
digest=$(keytool -exportcert -keystore "$ANDROID_KEYSTORE_PATH" -alias "$ANDROID_KEY_ALIAS" \
    -storepass:env ANDROID_KEYSTORE_PASSWORD | sha256sum | cut -d' ' -f1)
grep -F "certificate SHA-256 digest: $digest" "$tmp/signer"
jarsigner -verify -strict -keystore "$ANDROID_KEYSTORE_PATH" -storepass:env ANDROID_KEYSTORE_PASSWORD \
    "$bundle" "$ANDROID_KEY_ALIAS"
"$sdk/zipalign" -c -P 16 4 "$apk"
"$sdk/aapt" dump badging "$apk" >"$tmp/badging"
grep -F "package: name='app.termorganize' versionCode='3' versionName='1.1.0'" "$tmp/badging"
grep -F '# compiler: R8' "$mapping"
grep -F 'app.termorganize.work.SeatCheckWorker -> app.termorganize.work.SeatCheckWorker:' "$mapping"
grep -F 'app.termorganize.data.AppDatabase_Impl -> app.termorganize.data.AppDatabase_Impl:' "$mapping"
legal=app/src/main/assets/legal
cmp LICENSE "$legal/LICENSE.txt"
for name in LICENSE.txt APACHE-2.0.txt MPL-2.0.txt PRIVACY.txt THIRD_PARTY_NOTICES.txt; do
    test -s "$legal/$name" || { echo "Missing legal asset: $name" >&2; exit 1; }
done
for asset in "$legal"/*; do
    path="assets/legal/${asset##*/}"
    unzip -p "$apk" "$path" | cmp - "$asset"
    unzip -p "$bundle" "base/$path" | cmp - "$asset"
    echo "Verified $path in APK and AAB"
done

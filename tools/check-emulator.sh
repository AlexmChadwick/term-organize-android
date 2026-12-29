#!/usr/bin/env bash
# Copyright (C) 2026 Term Organize contributors.
# SPDX-License-Identifier: AGPL-3.0-only
# Called by check-release.sh inside the build lock on a clean Linux runner.
set -euo pipefail
apk=${1:?Missing release APK}
shift
export ANDROID_SERIAL=emulator-5554
export ANDROID_AVD_HOME
ANDROID_AVD_HOME=$(mktemp -d)
trap 'rm -rf "$ANDROID_AVD_HOME"' EXIT
if adb devices | grep -qE '[[:space:]](offline|device|unauthorized)$'; then
    echo "Use a clean runner without attached devices" >&2
    exit 1
fi
echo no | avdmanager create avd -n check -d pixel_5 -k 'system-images;android-35;google_apis;x86_64'
"$ANDROID_HOME/emulator/emulator" -avd check -port 5554 -no-window -no-snapshot -no-audio \
    -no-boot-anim -gpu swiftshader_indirect -cores 2 >"$ANDROID_AVD_HOME/emulator.log" 2>&1 &
pid=$!
trap 'kill "$pid" 2>/dev/null || true; wait "$pid" || true; rm -rf "$ANDROID_AVD_HOME"' EXIT
if ! timeout 240 bash -c 'until adb shell getprop sys.boot_completed 2>/dev/null | grep -q 1; do sleep 2; done'; then
    tail -50 "$ANDROID_AVD_HOME/emulator.log"
    exit 1
fi

adb shell input keyevent KEYCODE_WAKEUP
adb shell wm dismiss-keyguard
adb shell cmd connectivity airplane-mode enable
adb shell svc wifi disable
adb shell svc data disable
adb install "$apk"
adb shell am start -W -n app.termorganize/.MainActivity
for _ in {1..30}; do
    adb exec-out uiautomator dump /dev/tty >"$ANDROID_AVD_HOME/home.xml" || true
    if grep -q 'Unofficial, not affiliated with Northeastern University or Sandbox' "$ANDROID_AVD_HOME/home.xml" &&
       grep -q 'Refresh this term from Banner' "$ANDROID_AVD_HOME/home.xml"; then
        echo "Minified app loaded the bundled catalog and disclaimer offline."
        adb uninstall app.termorganize
        "$@"
        exit 0
    fi
    sleep 2
done
adb logcat -b crash -d
echo "Release home screen did not load" >&2
exit 1

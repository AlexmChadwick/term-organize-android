# Android release checklist for 1.1.0

**Do not distribute this candidate yet.** Term Organize is unofficial and not affiliated with Northeastern University or Sandbox. Keep that statement visible in the app and listings. This checklist stops before any external submission. No command below creates a tag, release or store transaction.

| Step | Status | Evidence or remaining action |
| --- | --- | --- |
| 1. Review existing work | done | [Draft #44](https://github.com/AlexmChadwick/term-organize-android/pull/44) includes [#39](https://github.com/AlexmChadwick/term-organize-android/pull/39) through [74ae9b5](https://github.com/AlexmChadwick/term-organize-android/commit/74ae9b5122dceb892fb6c14d0b93c4abd8445e75). Review #39 first. |
| 2. Check app identity | done | `app.termorganize`, version 1.1.0, code 3, min SDK 26, compile and target SDK 36. The existing GitHub draft `v1.1.0-rc.1` used code 2. Do not ship its files. |
| 3. Confirm Play history | needs Alex | Check every track and App Bundle Explorer for the package, highest used code and signing identity. If 3 is taken or too low, increment it in Gradle, the verifier, changelog filename, F-Droid metadata and docs. Rerun all checks. |
| 4. Check sources and notices | done | Settings displays the AGPL-3.0 source offer and opens the [Android repository](https://github.com/AlexmChadwick/term-organize-android). `SettingsRowTest` checks the text and browser intent. `LegalNoticesTest` checks the exact URL, the offer in [NOTICE.md](../NOTICE.md) and the full AGPL-3.0-only, Apache 2.0 and MPL 2.0 texts. Settings opens these licenses offline. Keep the notices, license and original catalogs intact. |
| 5. Confirm distribution rights | needs Alex | Review the store terms against [NOTICE.md](../NOTICE.md), including SearchNEU attribution and AGPL terms. Confirm permission to distribute the two bundled university catalogs and any screenshots. No claim that those catalogs are AGPL-licensed. |
| 6. Check code and release packaging | done | The [Android job at faf2974](https://github.com/AlexmChadwick/term-organize-android/actions/runs/52922386641/job/163845361807) passed Kotlin compilation, debug assembly, debug and release lint, the Banner guard and offline JVM tests. The release job verified the unsigned APK, R8 mapping, disposable-key APK and AAB signatures, ZIP alignment and bundletool validation. It compared all five bundled legal files with the source in both artifacts. See the jarsigner warnings below. |
| 7. Check emulator behavior | done | The [release job at faf2974](https://github.com/AlexmChadwick/term-organize-android/actions/runs/52922386641/job/163845361888) loaded the bundled catalog and disclaimer offline in the minified app on API 35. The debug instrumented search test passed on the same emulator. The [pull request run](https://github.com/AlexmChadwick/term-organize-android/actions/runs/52922391887) also passed. Recheck the [current head](https://github.com/AlexmChadwick/term-organize-android/pull/44/checks) after each push. |
| 8. Check production signing | needs Alex | CI uses a disposable key. Confirm the production signing inputs, certificate identity and key continuity in a trusted environment. |
| 9. Test on devices | needs Alex | Check update from a previous build with the same signing identity, permissions, exports, background work, widgets, accessibility and a 16 KB page-size device. Use only synthetic records with identifying fields empty. |
| 10. Review listing and disclosures | done | [English listing](../fastlane/metadata/android/en-US), code-specific release notes, [Data safety worksheet](PLAY_DATA_SAFETY.md) and [in-app policy](../app/src/main/assets/legal/PRIVACY.txt) are drafted. |
| 11. Confirm privacy and store details | needs Alex | Approve handling of automatic lookups, cookies, IP logging, backups and user exports. Supply a public policy URL, monitored support email and approved graphics. Complete the console review below. |
| 12. Review alternative distribution | done | The disabled [F-Droid recipe](../fdroid/metadata/app.termorganize.yml) pins the source tested in steps 6 and 7. fdroidserver 2.4.6 lint passed with the fdroiddata categories and `rewritemeta --list` reported no changes. Automatic updates are off. |
| 13. Submit to F-Droid | blocked | The recipe is disabled pending catalog redistribution review. No F-Droid server build or submission. This route is optional. |
| 14. Preserve source and approve rollout | needs Alex | Verify the exact build and matching public source, keep checksums and R8 mapping, and choose distribution channels and rollout. |
| 15. Publish | blocked | No approval to merge, mark ready, tag, create a release, send anything to a store or incur costs. Only Alex can authorize and perform these actions separately. |

## Recheck the candidate

Run from the repository root in Bash on the shared Linux builder. Use JDK 17, Android SDK platform 36 and Build Tools 36.0.0, platform tools, OpenSSL, Python 3, ShellCheck and GitHub CLI. Point `JAVA_HOME` and `ANDROID_HOME` at installed tools. Keep temporary data under `/tmp`. The builder's shared lock is the only file used under `/workspace`.

```bash
set -euo pipefail
export TMPDIR=/tmp
export GRADLE_USER_HOME="${GRADLE_USER_HOME:-/tmp/term-organize-gradle}"
export ANDROID_USER_HOME="${ANDROID_USER_HOME:-/tmp/term-organize-android}"
export PATH="$JAVA_HOME/bin:$ANDROID_HOME/platform-tools:$ANDROID_HOME/build-tools/36.0.0:$PATH"
lock=/workspace/.native-build.lock
git status --short
git rev-parse HEAD
gh pr view 44 --json isDraft,baseRefName,baseRefOid,headRefOid
gh pr checks 44 --watch
gh run list --commit "$(git rev-parse HEAD)" --workflow ci.yml
base=$(gh pr view 44 --json baseRefOid --jq .baseRefOid)
git merge-base --is-ancestor "$base" HEAD
git diff --check "$base...HEAD"
python3 tools/check-dashes.py "$base...HEAD"
python3 tools/test-check-dashes.py
python3 tools/verify-seat-parity.py
python3 tools/verify-release-metadata.py
shellcheck tools/*.sh
cmp LICENSE app/src/main/assets/legal/LICENSE.txt
if grep -rn 'FakeBannerClient' app/src/main; then exit 1; fi
```

Check for a clean tree and successful push and pull request runs on the same head. If #39 moves, merge the updated `origin/docs/android-parity-and-dash-guard` into the draft and repeat verification. On the shared builder, use CI if the lock is busy or less than 5 GB is free. Leave all signing inputs unset for the unsigned and test-key builds.

```bash
unset ANDROID_KEYSTORE_PATH ANDROID_KEYSTORE_PASSWORD ANDROID_KEY_ALIAS ANDROID_KEY_PASSWORD
flock -n "$lock" ./gradlew --no-daemon :app:prepareDebugUnitTests :app:lint :app:lintRelease :app:assembleDebug :app:compileDebugAndroidTestKotlin :app:compileReleaseKotlin
flock -n "$lock" tools/verify-banner-release.sh
flock -n "$lock" ./gradlew --no-daemon :app:test
flock -n "$lock" tools/check-release.sh --no-daemon --max-workers=2
```

CI preloads the Robolectric SDK and restricts the test JVM to loopback in [ci.yml](../.github/workflows/ci.yml). The local command can fetch missing dependencies. Release host tests are disabled because the Compose test host is debug-only. The signing test rejects partial inputs, builds unsigned, then uses an ephemeral PKCS12 with a random password. It verifies R8 mapping, Room and WorkManager names, package and version, APK signer, ZIP alignment, bundle structure and signer, and every file in `assets/legal` in both artifacts. Test outputs live under `app/build/signing-test/`. The script removes the key and signed copies on exit.

For a clean KVM runner with the Android 35 Google APIs x86_64 image, emulator, adb and avdmanager installed, use the following command in place of the last line. It creates an isolated AVD, disables connectivity, checks the catalog and disclaimer on the release home screen and runs the debug test with a Banner fixture.

```bash
flock -n "$lock" tools/check-release.sh --emulator --no-daemon --max-workers=2
```

## Sign only in a trusted environment

Alex must confirm the existing PKCS12 and its backup. Use the upload key registered for the Play app. A Play-managed app signing key can differ from the upload key. Compare the direct APK signer with prior direct installs separately. Never put credentials in the checkout, command arguments, Gradle properties, artifacts or PR logs. Do not use a debug certificate or a new key to replace an existing signing identity.

| Gradle environment | Source Alex must verify |
| --- | --- |
| `ANDROID_KEYSTORE_PATH` | Absolute path to a private PKCS12 outside Git. The tag workflow decodes Actions secret `ANDROID_KEYSTORE_BASE64` to a temporary file and removes it after verification. |
| `ANDROID_KEYSTORE_PASSWORD` | Store password from the secret manager or same-named Actions secret. |
| `ANDROID_KEY_ALIAS` | Upload key alias from the secret manager or same-named Actions secret. |
| `ANDROID_KEY_PASSWORD` | Private key password from the secret manager or same-named Actions secret. |

Inspect names only. Run the rest **only after Alex approves the exact source and injects the four environment variables** in a clean private shell. This produces local files only. Keep shell tracing disabled.

```bash
gh secret list --json name --jq '.[] | select(.name | startswith("ANDROID_")) | .name'
set +x
umask 077
flock "$lock" ./gradlew --no-daemon --no-configuration-cache -PrequireReleaseSigning :app:assembleRelease :app:validateReleaseBundle
flock "$lock" tools/verify-signed-release.sh
out=app/build/outputs
apk="$out/apk/release/app-release.apk"
aab="$out/bundle/release/app-release.aab"
sha256sum "$apk" "$aab" "$out/mapping/release/mapping.txt"
unzip -p "$aab" BUNDLE-METADATA/com.android.tools.build.obfuscation/proguard.map | sha256sum
aapt dump permissions "$apk"
flock "$lock" ./gradlew --no-daemon :app:dependencies --configuration releaseRuntimeClasspath
unset ANDROID_KEYSTORE_PATH ANDROID_KEYSTORE_PASSWORD ANDROID_KEY_ALIAS ANDROID_KEY_PASSWORD
```

`:app:validateReleaseBundle` depends on `:app:bundleRelease` and runs bundletool. Match the APK certificate SHA-256 printed by the verifier against the approved upload certificate. Check the mapping for this build, save a private copy and preserve the exact source SHA and checksums.

On the disposable-key bundle in step 6, jarsigner warned about unsigned ZIP attributes and a missing manifest when reading via `JarInputStream`. Strict verification against the alias and bundletool validation both passed. Require both checks on the production bundle and investigate any unsigned entries or signer mismatch.

The existing [tag workflow](../.github/workflows/release.yml) reacts to a `v*` tag push and creates a GitHub draft with an APK, AAB and checksums. It does not submit to Play. Do not trigger it as a test or reuse the older RC draft. The normal PR jobs require no signing secrets.

## Device and store review

Use a dedicated test phone, with no student data. Set `ANDROID_SERIAL` to the serial of the test phone listed by `adb devices -l` before installation. Test on a clean profile and repeat over a previous version with a matching key. Do not uninstall a real installation to work around a signature mismatch.

```bash
adb devices -l
flock "$lock" adb -s "$ANDROID_SERIAL" install -r "$apk"
flock "$lock" adb -s "$ANDROID_SERIAL" shell am start -W -n app.termorganize/.MainActivity
flock "$lock" adb -s "$ANDROID_SERIAL" shell getconf PAGE_SIZE
# Open each screen on the test phone and check for personal details before capture.
screens=$(mktemp -d)
adb -s "$ANDROID_SERIAL" exec-out screencap -p > "$screens/home.png"
flock "$lock" adb -s "$ANDROID_SERIAL" shell am start -W -a android.intent.action.VIEW -d 'termorganize://search?q=CS3000' -p app.termorganize
# Wait until the search results are visible.
adb -s "$ANDROID_SERIAL" exec-out screencap -p > "$screens/search.png"
```

- **Needs Alex.** Check Android 8 and a current Android version. Verify a 16384 page size on the 16 KB target. Try offline search, adding courses, generating a schedule, restarting, widgets, TalkBack and enlarged text. Confirm the disclaimer, source link, privacy policy and version in Settings.
- **Needs Alex.** Check a public term refresh and program lookup. Exercise denied and granted notifications and calendar access, overnight seat checks, a synthetic PDF and JSON round trip and calendar file export. Check the pending [export privacy](https://github.com/AlexmChadwick/term-organize-android/pull/30), [seat alert](https://github.com/AlexmChadwick/term-organize-android/pull/32) and [calendar](https://github.com/AlexmChadwick/term-organize-android/pull/38) work before relying on those behaviors. This candidate requests read and write calendar access. Check that the picker shows only visible writable calendars with their accounts. Cancel without adding events, then confirm a specific calendar and check the destination. It declares notification permission but has no Android 13 permission prompt. Recheck disclosures if those changes land.
- **Needs Alex.** In [Play Console](https://play.google.com/console/) verify developer access and testing eligibility, package name, signing enrollment, target API and availability. Review the [listing fields](https://support.google.com/googleplay/android-developer/answer/9859152?hl=en), Education category, support address, app icon, feature graphic and real phone screenshots. Use the four files under `fastlane/metadata/android/en-US/`, including `changelogs/3.txt`. Do not use a store uploader during preparation.
- **Needs Alex.** Review App content, access without login, ads declaration, target audience, content rating questionnaire, permissions, Data safety and privacy URL. Confirm that the URL works signed out, has no geographic restriction and matches the in-app text. Do not claim a rating or verification before one is assigned.
- **Needs Alex.** For approved distribution, use the AAB for Play and the APK for direct installs. Ensure the matching complete source is available alongside the binary with build instructions, notices and license. Review any Play warnings and pre-launch results, pick a rollout and support plan and check for regressions before expanding. If a build fails, stop rollout and fix forward with a higher version code.

## F-Droid draft

The [metadata reference](https://f-droid.org/en/docs/Build_Metadata_Reference/) calls for a full commit ID. The [draft recipe](../fdroid/metadata/app.termorganize.yml) pins the app source tested in step 7. Before any submission, compare that tree with the approved source, update the pin if needed, review the [inclusion policy](https://f-droid.org/en/docs/Inclusion_Policy/) and any applicable anti-features, and resolve redistribution rights. Keep the build disabled until then. F-Droid uses an unsigned release build without any Alex signing inputs.

Run the metadata checks with fdroidserver 2.4.6 and the upstream category list. Omit icon references to avoid downloading unrelated images.

```bash
scratch=$(mktemp -d)
mkdir -p "$scratch/metadata" "$scratch/config"
cp fdroid/metadata/app.termorganize.yml "$scratch/metadata/"
curl -fsSL https://gitlab.com/fdroid/fdroiddata/-/raw/master/config/categories.yml | sed '/^  icon:/d' > "$scratch/config/categories.yml"
(cd "$scratch" && fdroid lint app.termorganize && fdroid rewritemeta --list app.termorganize)
pin=$(awk '/^    commit:/ {print $2}' fdroid/metadata/app.termorganize.yml)
git diff --exit-code "$pin" HEAD -- app build.gradle.kts gradle gradlew gradlew.bat gradle.properties settings.gradle.kts tools .github/workflows
```

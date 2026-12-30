# Term Organize for Android

**Unofficial.** Term Organize is not affiliated with or endorsed by Northeastern University or Sandbox. It is not an official audit, registration, or advising tool.

This is a Kotlin and Jetpack Compose app (Material 3) for searching Northeastern courses, building a weekly schedule, and checking a degree plan against catalog requirements. It is an Android port of [Term Organize](https://github.com/AlexmChadwick/Northeastern-Term-Organize). The in-app disclaimer is in `app/src/main/res/values/strings.xml`. Course listings come from Northeastern's public Banner class search. Program pages, when you load one, come from the public academic catalog.

The app is free software under the GNU Affero General Public License, version 3 only. Portions of the Banner client, catalog builder, requisites, schedule generator, and seat-alert rules are derived from [SearchNEU](https://github.com/sandboxnu/searchneu). See [NOTICE.md](NOTICE.md), which also lists the third-party libraries, and [LICENSE](LICENSE). Course and catalog text is published by Northeastern University and is not covered by the AGPL grant.

The [Play Store copy](fastlane/metadata/android/en-US), [Data safety answers](docs/PLAY_DATA_SAFETY.md) and [F-Droid metadata](fdroid/metadata/app.termorganize.yml) are drafts. See the [Android release checklist](docs/RELEASE_CHECKLIST.md) for verification and outstanding approvals. The version in `app/build.gradle.kts` is 1.1.0 (`versionCode` 3, after code 2 in the earlier release candidate). Settings shows that version name.

Paths below are under `app/src/main/java/app/termorganize/` unless another path is given.

## Platforms and status

- [Android](https://github.com/AlexmChadwick/term-organize-android) is this Kotlin port. Its [release workflow](.github/workflows/release.yml) runs on `v*` tags and creates a GitHub draft with an APK, an app bundle and checksums. It has no store upload step.
- The [macOS and iOS reference](https://github.com/AlexmChadwick/Northeastern-Term-Organize) has its own [releases](https://github.com/AlexmChadwick/Northeastern-Term-Organize/releases).
- See the [web](https://github.com/AlexmChadwick/term-organize-web), [Linux](https://github.com/AlexmChadwick/term-organize-linux) and [Windows](https://github.com/AlexmChadwick/term-organize-windows) projects for their current build and release status.

## What it does

**Search.** The search field takes a course, a professor, a CRN, or a shorthand such as `orgo`, `fundies`, or `cs3000`. Close spellings still match (`logic/search/SearchEngine.kt`, `ui/Screens.kt`). Filters include:

- All, Undergrad, or Grad. Undergrad is a course number below 5000. Grad is 5000 and above (`logic/search/SearchEngine.kt`, chips in `ui/Screens.kt`).
- The filter sheet shows up to 24 subjects, 8 campuses and 6 section types from the open term. You can also filter by NUpath, level (1000 through 9000), minimum credits (1, 3 or 4), honors, open seats, prerequisites, corequisites, instruction mode, meeting days and preset start or end times (`logic/search/SearchEngine.kt`, `ui/Screens.kt`). "Open seats only" uses the waitlist-aware count below.
- The no-prerequisite and no-corequisite switches apply only after that course's catalog details have been loaded.

A matching five-digit CRN has its own card that opens the section. Search lists up to 80 course results and 5 professor hits. With a nonblank query and no filters, the app checks an on-device AndroidX AppSearch index if there are no course or CRN matches (`logic/search/CourseAppSearch.kt`, `ui/Screens.kt`). Recent searches appear as chips.

Fall 2026 (`assets/catalog/term-202710.json.gz`) and Spring 2027 (view only, `assets/catalog/term-202730.json.gz`) ship in the app. A fresh install opens the newest bundled term (`data/CatalogStore.kt`). Other Banner terms download on demand and stay under `files/catalogs/`. Home can refresh the open term from Banner (`ui/AppModel.kt`, `ui/Screens.kt`).

**Course page.** Title, credits, NUpath, description, prerequisite and corequisite trees, "prerequisite for", and sections (`ui/Screens.kt`). Refresh seats from Banner, or ask which older terms offered the course (`ui/AppModel.kt`). A CPS-only section, or a course whose loaded sections are CPS-only, shows "Restricted to CPS (College of Professional Studies) students". A mix shows "Some sections are CPS only" (`core/model/SectionRestriction.kt`, `ui/Screens.kt`).

**Seats.** A section with a waitlist queue is not open, even when Banner still reports seats remaining. Freed seats are treated as going to the waitlist first, so `openSeats` is 0 while `waitlistCount` is above 0 (`core/model/Models.kt`). The section line shows "Full", "N of M open", or "N open" when capacity is unknown, then "Waitlist 7/10" when waitlist capacity is above 0, or "Waitlist 7" when there is a queue and capacity is unknown, joined with a comma (`ui/Screens.kt`, `SectionSeatsText`). TalkBack gets one merged description that includes the waitlist numbers (`seatsSpokenLabel`).

**Schedule.** Named plans for the open term, a week grid, and online or TBA sections listed under the grid (`ui/Screens.kt`). Overlapping meetings get a conflict dot and an error-colored border. The spoken description of that block says it conflicts with another class (`logic/schedule/CalendarEvent.kt`, `logic/schedule/CalendarLayout.kt`, `ui/Screens.kt`). A variable-credit row has a stepper. The choice is a whole number inside Banner's low and high (`core/model/VariableCredits.kt`, `ui/Screens.kt`).

Presets cover morning person, night owl, long weekends, and compact days (`logic/schedule/Schedule.kt`). A short description of the week ("nothing after 4pm", "Fridays off", "in person") is parsed on the device (`logic/nl/PreferencesParser.kt`, `ui/Screens.kt`). Generate builds non-overlapping combinations, scores them, and shows reasons. When nothing fits, the screen lists blockers, conflicts, and move suggestions (`logic/schedule/ScheduleEngine.kt`, `ui/Screens.kt`). A matching semester on a degree plan can fill the schedule (`ui/AppModel.kt`).

**Calendar export.** Share an `.ics` file or add events to a device calendar. Export includes weekly meetings with usable times, days and dates, plus the first final per selected section if it has a valid date. Direct insertion needs access to find and write a calendar. You can also share a PNG listing up to 12 sections and copy selected CRNs to the clipboard (`logic/schedule/ScheduleExport.kt`, `ui/AppModel.kt`, `ui/Screens.kt`).

**Degree plan.** Import a degree-audit "View Plan" PDF from the system picker or by opening the file in the app, edit completed and planned courses, and export a PDF in the same layout (`logic/degree/DegreePlan.kt`, `logic/degree/DegreePlanPdf.kt`, `AndroidManifest.xml`, `ui/Screens.kt`). The plan warns about a course added twice and about a missing prerequisite. On a variable-credit plan row, you can step down to zero to record an attempt that earned no credit. That attempt does not satisfy a requirement or prerequisite. Co-ops and courses offered for zero credit still count. You can record that one course counts as another, and ask for suggestions when a number looks retired (`core/model/EquivalenceSuggester.kt`, `ui/Screens.kt`).

**Degree audit.** Load programs from `catalog.northeastern.edu` and run the audit on the device. The screen shows how many requirements are satisfied, each rule's status, note checks (including NUpath), unused courses, petition questions about course numbers, and a waive action (`logic/degree/ProgramCatalog.kt`, `logic/degree/DegreeAudit.kt`, `logic/degree/AuditEngine.kt`, `logic/degree/DegreePetitionQuestions.kt`, `ui/Screens.kt`). The same screen states the unofficial-app disclaimer.

**Offering history.** For courses on the plan, the app keeps about two years of Northeastern terms and can suggest moving a course that is not taught in the semester where it is planned (`logic/offering/OfferingHistoryRepository.kt`, `ui/Screens.kt`).

**Watchlist.** "Alert me if a seat opens" stores the CRN. WorkManager checks watched sections about every 15 minutes when background checks are on. If a seat opens, or a waitlist spot opens on a section that is still not open, it tries to post one notification for the first opening in that check. Android 13 and later may require enabling notifications in system settings (`logic/watchlist/Watchlist.kt`, `work/SeatWorker.kt`, `ui/Screens.kt`).

**Also on the device.**

- Free rooms for the next 30, 60, or 90 minutes, and a room's bookings (`logic/rooms/Rooms.kt`, `ui/Screens.kt`).
- Professors teaching this term, a teaching week, and the institutional email when one was kept. A button opens a Rate My Professors search for that name (`logic/professors/Professors.kt`, `ui/Screens.kt`).
- Glance widgets: Up next, and today's agenda (`widget/Widgets.kt`, `AndroidManifest.xml`).
- Links `termorganize://` and `neuclasssearch://` for search, schedule, the next class, a course, and a section. Launcher shortcuts for search, the schedule, and the next class (`MainActivity.kt`, `AndroidManifest.xml`, `app/src/main/res/xml/shortcuts.xml`).
- Settings for dynamic color, system or light or dark theme, weekends on the grid, and background seat checks. JSON export and import. The settings screen says iCloud sync from the Apple apps is not available on Android (`ui/Theme.kt`, `ui/Screens.kt`).
- Material 3 navigation for Home, Search, Schedule, Degree, and More. The suite uses a bar on a narrow window and a rail when the window is wider. At 840dp or more, search shows the list and the course together (`ui/Screens.kt`).

## Instructor emails and your data

Instructor email fields with leading or trailing whitespace are discarded. Inside a field, spaces, commas, semicolons and angle brackets separate addresses. Each address must have a single `@` and an exact ASCII domain of `northeastern.edu` or `neu.edu`, ignoring case. Subdomains, trailing dots and non-ASCII lookalikes fail the check (`core/model/Models.kt`, `Instructor.institutionalEmail`). Banner results pass through that filter (`core/banner/Banner.kt`). A catalog is filtered again when it is loaded or saved (`data/CatalogStore.kt`).

The app does not create an account and does not upload plans, searches, or the watchlist to a Term Organize server. Those records are one JSON document in a Room database on the device, `term-organize.db` (`data/Store.kt`, `logic/degree/UserData.kt`). A degree-plan PDF can include a Student line and a Student ID line. The parser keeps both on the local plan (`logic/degree/DegreePlan.kt`). Exporting that plan as a PDF writes them back when a student name is present (`ui/AppModel.kt`). The **Export data** button in Settings includes both fields in the JSON file when present. Review either file before you share it. The app writes exports to its `cache/share` directory, where copies can remain after sharing.

The app itself sends that document nowhere, but the manifest leaves Android's backup on (`android:allowBackup="true"` in `AndroidManifest.xml`). If backup is on for the phone, Android may copy the app's data, including an imported plan's student name and ID, to the backup account or to a new phone during setup.

The [privacy policy](app/src/main/assets/legal/PRIVACY.txt) is available offline under More > Settings and legal > Privacy policy. Opening a degree plan can send individual course codes to Banner to check details and past offerings. Watches can trigger background lookups even if notifications are blocked. Turn off Background seat checks in Settings to stop those requests.

Widget state is `widget-schedule.json` in app files (`data/Store.kt`). Downloaded catalogs are `files/catalogs/term-<code>.json` (`data/CatalogStore.kt`). Offering history is `files/course-info/offering-history.json`, and extra course info is `files/course-info/course-info.json` (`logic/offering/OfferingHistoryRepository.kt`, `logic/offering/CourseInfoRepository.kt`).

At startup the app checks the term list at `nubanner.neu.edu`. Course details, restrictions, seat checks and offering history also use Banner. Requests can include term and course codes from a degree plan or watchlist. Background seat checks default to on. The switch in Settings controls the requests independently of notification permission. Loading programs fetches the index from `catalog.northeastern.edu`. Selecting a program fetches its requirements (`core/banner/BannerClient.kt`, `ui/AppModel.kt`, `work/SeatWorker.kt`).

The Rate My Professors button opens a browser search with the instructor's name. The source and license links also open external sites. Follow Northeastern University's terms of use for course and catalog data. Keep student details out of issues, screenshots and test files.

## Build and run

From `app/build.gradle.kts` and `build.gradle.kts`:

- JDK 17 (`sourceCompatibility`, `targetCompatibility`, and Kotlin `jvmTarget`).
- Android SDK platform 36, build-tools 36.0.0 (`compileSdk`, `buildToolsVersion`).
- `minSdk` 26, `targetSdk` 36. The phone needs Android 8.0 or newer.
- Android Gradle Plugin 8.13.0, Kotlin 2.2.20. The wrapper is Gradle 8.14.3.

GitHub Actions (`.github/workflows/ci.yml`) uses Temurin 17 and installs `platforms;android-36` and `build-tools;36.0.0`.

Set the paths to the installed JDK and SDK. On the shared Linux builder, wrap native commands in `flock /workspace/.native-build.lock` as `docs/RELEASE_CHECKLIST.md` does.

```bash
export JAVA_HOME=/usr/lib/jvm/java-17-openjdk-amd64
export ANDROID_HOME="$HOME/Android/Sdk"
export PATH="$JAVA_HOME/bin:$ANDROID_HOME/platform-tools:$PATH"
./gradlew test  # JUnit + Robolectric
./gradlew :app:lint :app:lintRelease
./gradlew assemble
```

`./gradlew test` runs the debug unit-test variant. Release unit tests are not registered: Compose hosts need `ui-test-manifest`, and that dependency stays on `debugImplementation` so the test activity is not in the release APK (`app/build.gradle.kts`). `:app:testDebugUnitTest` runs the same suite.

`assemble` writes:

- `app/build/outputs/apk/debug/app-debug.apk`
- `app/build/outputs/apk/release/app-release-unsigned.apk` without signing inputs, or `app-release.apk` with them

Release builds use R8 and resource shrinking. Signing reads four environment variables only. Set `ANDROID_KEYSTORE_PATH` to an absolute path to a private PKCS12 file outside the repository and supply `ANDROID_KEYSTORE_PASSWORD`, `ANDROID_KEY_ALIAS` and `ANDROID_KEY_PASSWORD` through a secret manager. A partial configuration fails. Leave all four unset for an unsigned build. Add `-PrequireReleaseSigning` to fail if any input is missing. No release falls back to the debug key.

Copy the debug APK to the phone. In Settings, Apps, Special app access, Install unknown apps, allow the file manager. Open the APK and install it. Android Studio can also run the `app` configuration.

GitHub Actions (`.github/workflows/ci.yml`) runs three jobs on Ubuntu for each push and pull request. `android` runs lint, builds the debug APK, compiles the instrumented tests, checks the release Banner code (`tools/verify-banner-release.sh`) and the documented seat wording (`tools/verify-seat-parity.py`), runs `./gradlew test` with no outside network, and uploads the debug APK.

`release` checks that partial signing fails, builds an unsigned release, then uses a disposable PKCS12 to verify the minified APK and Android App Bundle. It validates the bundle with bundletool. On an isolated API 35 emulator, CI checks that the offline release opens the bundled catalog with its disclaimer, then runs the debug instrumented test. Run `flock /workspace/.native-build.lock tools/check-release.sh --no-daemon` on the shared Linux builder without a device. Add `--emulator` before `--no-daemon` on a clean runner with the API 35 Google APIs x86_64 image and KVM. The script uses `app/build/signing-test/` and removes the temporary key and signed outputs. CI does not use production credentials or publish release artifacts.

`dashes` checks the Play text and shell scripts. It also fails when an added line has a literal U+2013, U+2014, or U+2212 character. Lines that already had one are left alone until they are edited. Use a plain hyphen, or an escape such as `\u2013` in code. To check committed work locally:

```bash
python3 tools/check-dashes.py origin/main...HEAD
```

For pull requests the guard compares the head to the merge base with the target branch. For an existing branch push it compares the old and new tips. On a new branch it uses the merge base with `origin/main` when available. The guard compares against an empty tree for the first push to main, a missing main branch or unrelated histories. Run `python3 tools/test-check-dashes.py` to exercise these cases in temporary repositories.

Unit tests read the bundled catalogs because the test source set includes `src/main/assets` (`app/build.gradle.kts`). The loader accepts `catalog/term-<code>.json.gz` or `catalog/term-<code>.json`, and decompresses gzip bytes (`ui/AppModel.kt`).

`app/src/androidTest` has one instrumented test (`AppInstrumentedTest.kt`). It needs a device:

```bash
./gradlew :app:connectedDebugAndroidTest
```

## License

[AGPL-3.0-only](LICENSE). If you distribute the app you must offer the corresponding source under the same license. The source for this app is <https://github.com/AlexmChadwick/term-organize-android>, and Settings links to it. If you distribute a modified build, change `LegalText.SOURCE_CODE_URL` (`logic/rooms/Rooms.kt`) to your own source.

# Term Organize for Android

**Unofficial.** Term Organize is not affiliated with or endorsed by Northeastern University or Sandbox. It is not an official audit, registration, or advising tool.

This is a Kotlin and Jetpack Compose app (Material 3) for searching Northeastern courses, building a weekly schedule, and checking a degree plan against catalog requirements. It is an Android port of [Term Organize](https://github.com/AlexmChadwick/Northeastern-Term-Organize). The in-app disclaimer (`app/src/main/res/values/strings.xml`) also says it is not affiliated with Sandbox. Course listings come from Northeastern's public Banner class search. Program pages, when you load one, come from the public academic catalog.

The app is free software under the GNU Affero General Public License, version 3 only. Portions of the Banner client, catalog builder, requisites, schedule generator, and seat-alert rules are derived from [SearchNEU](https://github.com/sandboxnu/searchneu). See [NOTICE.md](NOTICE.md) and [LICENSE](LICENSE). Course and catalog text is published by Northeastern University and is not covered by the AGPL grant.

This repository contains instructions for building and installing an APK locally. The version in `app/build.gradle.kts` is 1.1.0 (`versionCode` 2). Settings shows that version name.

Paths below are under `app/src/main/java/app/termorganize/` unless another path is given.

## Platforms and status

- **macOS / iOS (Swift reference):** [AlexmChadwick/Northeastern-Term-Organize](https://github.com/AlexmChadwick/Northeastern-Term-Organize) - Mac app released, latest v1.1.3 at [github.com/AlexmChadwick/Northeastern-Term-Organize/releases](https://github.com/AlexmChadwick/Northeastern-Term-Organize/releases). iPhone and iPad builds are sideload only (test builds only, not on the App Store or TestFlight).
- **Web:** [AlexmChadwick/term-organize-web](https://github.com/AlexmChadwick/term-organize-web) - port in development, with no published release or store listing.
- **Android:** [AlexmChadwick/term-organize-android](https://github.com/AlexmChadwick/term-organize-android) (this repository) - port in development, with no published release or store listing.
- **Linux:** [AlexmChadwick/term-organize-linux](https://github.com/AlexmChadwick/term-organize-linux) - port in development, with no published release or store listing.
- **Windows:** [AlexmChadwick/term-organize-windows](https://github.com/AlexmChadwick/term-organize-windows) - port in development, with no published release or store listing.

## What it does

**Search.** The search field takes a course, a professor, a CRN, or a shorthand such as `orgo`, `fundies`, or `cs3000`. Close spellings still match (`logic/search/SearchEngine.kt`, `ui/Screens.kt`). Filters include:

- All, Undergrad, or Grad. Undergrad is a course number below 5000. Grad is 5000 and above (`logic/search/SearchEngine.kt`, chips in `ui/Screens.kt`).
- Subject, NUpath, level (1000 through 9000), credits, campus, section type, honors, open seats, no prerequisites, no corequisites, in person or online, meeting days, and a start or end time (`logic/search/SearchEngine.kt`, `ui/Screens.kt`). "Open seats only" uses the waitlist-aware open check below.
- The no-prerequisite and no-corequisite switches apply only after that course's catalog details have been loaded.

A five-digit CRN is listed as its own card, and tapping it opens that section. Professor hits from the same search open a professor page. If the main search finds nothing and no filters are set, an on-device AndroidX AppSearch index is checked (`logic/search/CourseAppSearch.kt`, `ui/Screens.kt`). Recent searches are chips on the search screen.

Fall 2026 (`assets/catalog/term-202710.json.gz`) and Spring 2027 (`assets/catalog/term-202730.json.gz`) ship in the app. A fresh install opens the newest bundled term (`data/CatalogStore.kt`). Other Banner terms download on demand and stay under `files/catalogs/`. Home can refresh the open term from Banner (`ui/AppModel.kt`, `ui/Screens.kt`).

**Course page.** Title, credits, NUpath, description, prerequisite and corequisite trees, "prerequisite for", and sections (`ui/Screens.kt`). Refresh seats from Banner, or ask which older terms offered the course (`ui/AppModel.kt`). A CPS-only section, or a course whose loaded sections are CPS-only, shows "Restricted to CPS (College of Professional Studies) students". A mix shows "Some sections are CPS only" (`core/model/SectionRestriction.kt`, `ui/Screens.kt`).

**Seats.** A section with a waitlist queue is not open, even when Banner still reports seats remaining. Freed seats are treated as going to the waitlist first, so `openSeats` is 0 while `waitlistCount` is above 0 (`core/model/Models.kt`). The section line shows "Full", "N of M open", or "N open" when capacity is unknown, then "Waitlist 7/10" when waitlist capacity is above 0, or "Waitlist 7" when there is a queue and capacity is unknown, joined with a comma (`ui/Screens.kt`, `SectionSeatsText`). TalkBack gets one merged description that includes the waitlist numbers (`seatsSpokenLabel`).

**Schedule.** Named plans for the open term, a week grid, and online or TBA sections listed under the grid (`ui/Screens.kt`). Overlapping meetings get a conflict dot and an error-colored border. The spoken description of that block says it conflicts with another class (`logic/schedule/CalendarEvent.kt`, `logic/schedule/CalendarLayout.kt`, `ui/Screens.kt`). A variable-credit row has a stepper. The choice is a whole number inside Banner's low and high (`core/model/VariableCredits.kt`, `ui/Screens.kt`).

Presets cover morning person, night owl, long weekends, and compact days (`logic/schedule/Schedule.kt`). A short description of the week ("nothing after 4pm", "Fridays off", "in person") is parsed on the device (`logic/nl/PreferencesParser.kt`, `ui/Screens.kt`). Generate builds non-overlapping combinations, scores them and shows reasons. Choosing an option saves its sections and keeps the other options available for comparison. Generating again uses the current selections. A pinned CRN must belong to its course and pass the row’s filters and exclusions. Remove an unavailable selection to unpin it. When nothing fits, Schedule names the courses you can make optional, explains overlaps and walking time, and lists rule changes that found schedules (`logic/schedule/ScheduleSupport.kt`, `ui/Screens.kt`).

A matching degree-plan semester can fill a schedule. If a blocker belongs to that semester in the primary degree plan, Schedule checks offerings and prerequisites before suggesting moves or swaps. If a lookup times out, Schedule uses the course details and complete terms it already has. Applying a move updates both plans. A new arrival needs sections in the open term. Undo move restores the previous plans, selections and favorites while the action is available and neither plan has changed.

**Calendar export.** Share an `.ics` file or insert events through `CalendarContract` with calendar permission. Export includes timed weekly meetings with usable dates and each section’s first final if it has a valid start date. You can also share a PNG listing up to 12 selected sections and copy CRNs (`logic/schedule/ScheduleExport.kt`, `ui/AppModel.kt`, `ui/Screens.kt`).

**Degree plan.** Import a degree-audit "View Plan" PDF from the system picker or by opening the file in the app, edit completed and planned courses, and export a PDF with the plan, program, semesters and courses (`logic/degree/DegreePlan.kt`, `logic/degree/DegreePlanPdf.kt`, `AndroidManifest.xml`, `ui/Screens.kt`). The plan warns about a course added twice and about a missing prerequisite. Variable-credit rows use the same stepper. You can record that one course counts as another, and ask for suggestions when a number looks retired (`core/model/EquivalenceSuggester.kt`, `ui/Screens.kt`).

**Degree audit.** Load programs from `catalog.northeastern.edu` and run the audit on the device. The screen shows how many requirements are satisfied, each rule's status, note checks (including NUpath), unused courses, petition questions about course numbers, and a waive action (`logic/degree/ProgramCatalog.kt`, `logic/degree/DegreeAudit.kt`, `logic/degree/AuditEngine.kt`, `logic/degree/DegreePetitionQuestions.kt`, `ui/Screens.kt`). The same screen states the unofficial-app disclaimer.

**Offering history.** The app checks a two-year window of Northeastern terms, including summers. It marks missing history as unknown. Past offerings do not guarantee future availability (`logic/offering/OfferingHistoryRepository.kt`, `ui/Screens.kt`).

**Watchlist.** "Alert me if a seat opens" stores the CRN. WorkManager checks watched sections about every 15 minutes when background checks are on. If a seat opens, or a waitlist spot opens on a section that is still not open, it posts one notification for the first opening in that check (`logic/watchlist/Watchlist.kt`, `work/SeatWorker.kt`, `ui/Screens.kt`).

**Also on the device.**

- Free rooms for the next 30, 60, or 90 minutes, and a room's bookings (`logic/rooms/Rooms.kt`, `ui/Screens.kt`).
- Professors teaching this term, a teaching week, and the institutional email when one was kept. A button opens a Rate My Professors search for that name (`logic/professors/Professors.kt`, `ui/Screens.kt`).
- Glance widgets: Up next, and today's agenda (`widget/Widgets.kt`, `AndroidManifest.xml`).
- Links `termorganize://` and `neuclasssearch://` for search, schedule, the next class, a course, and a section. Launcher shortcuts for search, the schedule, and the next class (`MainActivity.kt`, `AndroidManifest.xml`, `app/src/main/res/xml/shortcuts.xml`).
- Settings for dynamic color, system or light or dark theme, weekends on the grid, and background seat checks. JSON export and import. The settings screen says iCloud sync from the Apple apps is not available on Android (`ui/Theme.kt`, `ui/Screens.kt`).
- Material 3 navigation for Home, Search, Schedule, Degree, and More. The suite uses a bar on a narrow window and a rail when the window is wider. At 840dp or more, search shows the list and the course together (`ui/Screens.kt`).

## Instructor emails and your data

Instructor email addresses are kept only when the domain is exactly `northeastern.edu` or `neu.edu`. The domain check is ASCII and case-insensitive. Subdomains, trailing dots, surrounding whitespace, extra `@` signs and non-ASCII domain lookalikes are rejected. Several addresses in one field are split on spaces, commas, semicolons, and angle brackets. Only the exact-domain ones are kept. An obfuscated string that is not one of those addresses is dropped with the rest (`core/model/Models.kt`, `Instructor.institutionalEmail`). Banner results pass through that filter (`core/banner/Banner.kt`). A catalog is filtered again when it is loaded or saved (`data/CatalogStore.kt`).

The app requires no account. It stores plans, searches and the watchlist locally. Those records are one JSON document in a Room database on the device, `term-organize.db` (`data/Store.kt`, `logic/degree/UserData.kt`). The manifest allows Android backup.

Degree-plan import skips student name and ID headers and does not save the source filename or path. The app ignores these fields in older JSON documents and omits them from new PDF and JSON exports. When the app starts and finds these fields in its stored document, it saves the document again without them. Older exports, earlier Android backups and unused database space can still contain them. Plan names and other free text remain in exports, so keep personal details out of those fields and review files before sharing.

Widget state is `widget-schedule.json` in app files (`data/Store.kt`). Downloaded catalogs are `files/catalogs/term-<code>.json` (`data/CatalogStore.kt`). Offering history is `files/course-info/offering-history.json`, and extra course info is `files/course-info/course-info.json` (`logic/offering/OfferingHistoryRepository.kt`, `logic/offering/CourseInfoRepository.kt`).

Schedule and Degree can request course details and offering history by course code and term. These requests, live sections, the term list and seat checks use `https://nubanner.neu.edu/StudentRegistrationSsb/ssb/` (`core/banner/BannerClient.kt`). Program requirements are read from `https://catalog.northeastern.edu/` when you tap Load catalog programs (`logic/degree/ProgramCatalog.kt`, `ui/AppModel.kt`).

## Build and run

From `app/build.gradle.kts` and `build.gradle.kts`:

- JDK 17 (`sourceCompatibility`, `targetCompatibility`, and Kotlin `jvmTarget`).
- Android SDK platform 36, build-tools 36.0.0 (`compileSdk`, `buildToolsVersion`).
- `minSdk` 26, `targetSdk` 36. The phone needs Android 8.0 or newer.
- Android Gradle Plugin 8.13.0, Kotlin 2.2.20. The wrapper is Gradle 8.14.3.

GitHub Actions (`.github/workflows/ci.yml`) uses Temurin 17 and installs `platforms;android-36` and `build-tools;36.0.0`.

```bash
export JAVA_HOME=/usr/lib/jvm/java-17-openjdk-amd64   # your JDK 17 path

# local.properties, if the SDK is not already on ANDROID_HOME
echo "sdk.dir=$HOME/android-sdk" > local.properties

./gradlew test                     # JUnit + Robolectric
./gradlew :app:lint
./gradlew assemble
```

`./gradlew test` runs the debug unit-test variant. Release unit tests are not registered: Compose hosts need `ui-test-manifest`, and that dependency stays on `debugImplementation` so the test activity is not in the release APK (`app/build.gradle.kts`). `:app:testDebugUnitTest` runs the same suite.

`assemble` writes:

- `app/build/outputs/apk/debug/app-debug.apk`
- `app/build/outputs/apk/release/app-release.apk`

With no `ANDROID_KEYSTORE_PATH`, `ANDROID_KEYSTORE_PASSWORD`, `ANDROID_KEY_ALIAS`, and `ANDROID_KEY_PASSWORD`, the release build is signed with the debug keystore. No signing keys are stored in this repository (`app/build.gradle.kts`).

Copy the debug APK to the phone. In Settings, Apps, Special app access, Install unknown apps, allow the file manager. Open the APK and install it. Android Studio can also run the `app` configuration.

GitHub Actions (`.github/workflows/ci.yml`) runs lint, assembles the debug APK, compiles the instrumentation tests and release Kotlin, checks the release Banner client, and runs `./gradlew test` with loopback only. A successful run uploads the debug APK as a workflow artifact. The tag workflow in `.github/workflows/release.yml` is separate and creates a draft release.

Unit tests read the bundled catalogs because the test source set includes `src/main/assets` (`app/build.gradle.kts`). The loader accepts `catalog/term-<code>.json.gz` or `catalog/term-<code>.json`, and decompresses gzip bytes (`ui/AppModel.kt`).

`app/src/androidTest` has one instrumented test (`AppInstrumentedTest.kt`). It needs a device:

```bash
./gradlew :app:connectedDebugAndroidTest
```

## License

[AGPL-3.0-only](LICENSE). If you distribute the app you must offer the corresponding source under the same license.

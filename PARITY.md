# Term Organize Android parity

This maps the SwiftUI app at [AlexmChadwick/Northeastern-Term-Organize](https://github.com/AlexmChadwick/Northeastern-Term-Organize) onto the Kotlin app in `app/`. Status is **ported**, **partial**, or **not ported**.

The Apple targets share one logic layer and two SwiftUI shells. Android uses an adaptive Compose UI with a navigation bar or rail. Mac windowing, menus and keyboard shortcuts have no direct equivalent here.

## Feature checklist

| Swift feature | Android | Status |
| --- | --- | --- |
| Search: codes, titles, shorthand, typos, CRN, professor, subject | `logic/search/SearchEngine.kt`, Search screen | Ported. Search tests use the bundled Fall 2026 catalog. Spring 2027 is bundled too; a fresh install opens the newest bundled term. |
| Filters: subject, NUpath, level, credits, campus, type, honors, open seats, instruction, days, time | `SearchFilters`, filter sheet | Ported |
| Course page: prereq/coreq tree, prerequisite for, sections, seats, waitlist | Course screen, `Requisite` | Ported |
| Live section refresh | `BannerClient.refreshCourse`, `CatalogBuilder.applyCourseRefresh` | Ported when Banner answers. Otherwise the stored snapshot stays. |
| Every Banner term, on demand, with a disk cache | `CatalogStore`, `TermMenu`, `AppModel.openTerm`, Home term chips | Ported. Fall 2026 and Spring 2027 are bundled. A fresh install opens the newest bundled term; a download of another term does not change that, because the last picker choice is not stored. Banner’s term endpoint pages with `offset` as a page index (`BannerTermList`); the home chips are the 10 newest Northeastern terms, 6 CPS, and 6 Law from that full list, plus any term already saved on disk (including both bundled snapshots). Choosing one downloads sections, instructors (`getFacultyMeetingTimes`), subjects, campuses, and attributes, merges known course details, and saves `files/catalogs/term-<code>.json`. The fresher of the download and the bundle wins. |
| Schedule plans, primary plan, week calendar, conflicts, notices | Schedule screen, `ResolvedPlan`, `ScheduleNotices` | Ported. The week grid uses the resolved plan’s calendar events, with one block per distinct weekday, time, and location in each selected section. Repeat meetings fold into one block that keeps every distinct date range, and conflict markers compare each range, so a later range still conflicts and the gaps between ranges do not (Swift keeps only the first range, so this is stricter than Swift). The grid widens its hours to fit every selected meeting and adds Saturday or Sunday when a meeting falls there, and lane width is set per group of overlapping blocks. Each block reads out course, day, time, room or Online, and conflict state, and untimed, TBA, and online-only sections are listed under the grid, where each row opens its course. Conflicting blocks carry a corner dot and a red outline, and the spoken label says so. Two plan rows for the same course never claim the same CRN, so selected sections, blocks, and conflicts are not doubled. The schedule lists time conflicts, full sections, missing courses, a heavy credit load, unlisted CRNs, and sections left over from a removed course, and can forget those CRNs. A plan can be duplicated (`Name Copy`). Plans saved under another term are listed and open that term. |
| Constraint generator, sampler, weight table, ranking reasons, no-result suggestions | `ScheduleEngine`, `ScheduleScoring.Weights`, `SchedulePreferenceRules` | Ported. The generator uses a bounded depth-first search and can sample when it reaches a limit. It gives up to four benefits and two caveats. Each row keeps its required status, exclusions and filters. A manual CRN must still belong to that course. The app reports missing or reassigned pins as unavailable and offers to clear them. Several matching selections on one row are alternatives. Choosing a generated option keeps the other options on screen. Other selection edits invalidate the result. A repeated course reserves its sibling rows' pins. When nothing fits, the screen distinguishes overlaps from short walks, names the rows that can become optional and shows counts for rule changes that found schedules. |
| Natural-language preferences | `logic/nl/PreferencesParser.kt` | Ported as a deterministic parser. It does not call Apple Intelligence and it does not send the sentence off the device. It is always available. |
| Export `.ics` | `ScheduleExporter.events`, `calendarText` | Ported. One VEVENT per timed weekly meeting with usable dates, plus the first final per section when it has a valid start date. Recurrence is `RRULE` with `BYDAY` and `UNTIL` (UTC for timed events, a date for all-day). Final exams are separate VEVENTs (timed with `TZID`, or `VALUE=DATE` with a next-day `DTEND`). The calendar carries a VTIMEZONE, and every line is folded at 75 octets (not characters) without splitting a character. |
| Android Calendar | `ScheduleExporter.insertAll` | Ported. Calendar insertion uses the same eligible events as the .ics file and requires calendar permission. Recurring rows use `DURATION` and `RRULE`. |
| Share image, copy CRNs | `AppModel` | Partial. The PNG lists up to 12 selected sections with their times and CRNs. Copy CRNs uses the selected sections resolved in the catalog. |
| Degree-plan PDF import (picker and Open with) | SAF `OpenDocument`, VIEW `application/pdf` | Ported. Skips student identity headers and discards the source filename. Swift keeps the name and ID. |
| Edit plan, prerequisite checks, repeat checks, totals | Degree screen, `DegreePlanAnalysis` | Ported. Duplicate makes a copy named “name copy”, with new ids for the plan, semesters, and courses, and row substitutions follow their copied rows. A zero-credit attempt stays in the plan but does not meet a prerequisite, show as completed, or absorb a scheduled retake (stricter than Swift). Co-ops and courses the catalog offers for zero credit still count. The Hours field names the choices a variable-credit course offers and rejects others, and the credit buttons on a plan row can go down to zero and back. |
| PDF export in the audit layout | `DegreePlanPdf.kt` | Ported. A4 with Helvetica, printed date, plan name, program and course lines. Student name and ID headers are omitted. Swift keeps the name and ID. |
| Autofill from a degree plan or another schedule | `DegreePlanAutofill` | Ported |
| Degree audit, optimal rebalance, petition course numbers | `AuditEngine`, `DegreePetitionQuestions` | Ported. Substitutions, demand and contest, required and choice fill, rebalance (budget 2000, steps 0..3), `ensureBestMatching`, hour trim, note checks, and the petition course-number questions. The degree screen asks the question and stores the answer. |
| Offering history and semester-move suggestions | `OfferingHistory`, `OfferingHistoryRepository`, `DegreePlanReordering` | Ported. Schedule checks the first four distinct blockers against the matching semester of the primary degree plan, considering the first row of each course. It loads planned prerequisites and candidate offering history directly. A timeout preserves known prerequisites, equivalences and completed terms. It prefers single moves and checks later courses for swaps when needed. Unknown history and prerequisites are labeled. Applying a move changes both plans together. Departures lose their selections and related favorites. If a repeated degree row has no CRN, or its CRN matches no schedule row, the move removes an unpinned schedule row first, then falls back to the first matching pinned row. New arrivals need sections in the current catalog. Undo restores both plans while the move is retained on screen and neither plan has changed. |
| Equivalences, renumbered courses, older terms | `CourseEquivalences`, `EquivalenceSuggester`, `CourseInfoStore`, `CourseTitleMatcher`, `checkOlderTerms` | Ported. Older terms query Banner. The degree screen’s Suggest equivalences button uses the same listed-together and similar-title rules as `EquivalenceSuggester` against the open catalog. Opening a degree plan calls `CourseInfoStore.load` and `loadAttributes`: prerequisites, Banner equivalents, and NUpath attributes for courses the open term does not list come from the disk cache, then from Banner. |
| Seat alerts | `SeatCheckWorker`, `WatchlistComparison` | Ported. Unique periodic work `seat-alerts`, 15 minutes, notification channel `seat-alerts`. A section with a waitlist queue (`waitCount > 0`) is not open, even with seats, so it does not trigger a seat alert. |
| Waitlist display | `CourseSection.waitlistLabel`, `availabilityLabel`, `isOpen` | Ported. A positive `waitlistCapacity` gives “Waitlist 7/10”. A queue without a known capacity gives “Waitlist 7”. With neither, the label is omitted. A positive `waitlistCount` sets `openSeats` to zero for search, schedule generation, scoring and alerts. With no reported seat limit, the open-only preference still rejects a section with a queue. The waitlist preference can allow it if there is room on the waitlist. Missing fields default to zero. |
| Free rooms | `RoomAvailability`, Rooms screen | Ported |
| Professors and teaching calendar | `ProfessorPage`, professor route | Ported, including a Rate My Professors search link |
| Widgets: Up next, daily agenda | Glance `UpNextWidget`, `AgendaWidget` | Ported |
| Deep links `termorganize://` and `neuclasssearch://` | `MainActivity.route` | Ported for search, schedule, next, course, and section |
| Siri / App Intents | `res/xml/shortcuts.xml` | Ported as static shortcuts: Search courses, My schedule, Next class |
| AppSearch course index | `logic/search/CourseAppSearch.kt` | Ported. Courses are indexed in AndroidX AppSearch local storage when a catalog opens, and published to platform storage when the device has it. In-app search still uses `SearchEngine`. AppSearch is consulted only when that search returns nothing. `SearchEngine` tests do not depend on the native Icing library. |
| Settings, disclaimer, license, export/import | Settings screen, Room, JSON | Ported. Dynamic color and dark mode are included. |
| iCloud / CloudKit sync | None | Not ported. There is no CloudKit on Android. Local Room storage plus JSON export/import is the replacement. `CloudSyncTests.swift` was not ported. |

## Swift file areas

| Swift area | Android | Status |
| --- | --- | --- |
| `Core/Model` (`Term`, `Course`, `DaySet`, meetings, catalog) | `core/model/Models.kt` | Ported |
| `Core/Model/Requisite` | `core/model/Requisite.kt` | Ported, including JSON `{s,n}` / `{and}` / `{or}` / `{test,score}` |
| `Core/Model/CourseEquivalences` | `core/model/Equivalences.kt` | Ported (union-find, order-independent roots) |
| `Core/Model/CourseTitleMatcher` | `core/model/TitleMatcher.kt` | Ported |
| `Core/Model/CourseInfo`, `CourseInfoStore`, equivalence suggestions | `CourseInfo`, `CourseInfoRepository`, `CourseInfoStore`, `EquivalenceSuggester` | Ported and tested. The degree screen starts the store’s Banner fetch for the plan’s courses, including NUpath attributes. |
| `Core/Banner/BannerClient` | `core/banner/BannerClient.kt` | Ported: paged terms, session, paged section download, faculty meeting times, subjects, campuses, attributes, offered-course probe, one-course refresh, catalog entry including the description (`fetchCourseInfo`), and per-course section search (`fetchSections`, used for attributes) |
| `Core/Banner/BannerParsers`, `CatalogBuilder` | `core/banner/Banner.kt` | Ported, including `merge` and `applyCourseRefresh` |
| `Core/Banner/CatalogArchive` (LZFSE) | `CatalogStore` JSON, gzip asset | Partial. The on-disk format is JSON. The Fall 2026 and Spring 2027 snapshots are the same catalogs, gzipped. LZFSE is not read. |
| `Services/CatalogRepository` | `data/CatalogStore.kt`, `AppModel.openTerm` | Ported for load, freshness, save, remote term list, and full-term sync |
| `Services/OfferingHistory` | `logic/offering/OfferingHistory.kt`, `OfferingHistoryRepository.kt` | Ported |
| `Core/ProgramCatalog` | `logic/degree/ProgramCatalog.kt` | Ported (edition URLs, program index, requirement tables). The live undergraduate index lists colleges, not degrees; `ProgramCatalogWalker` follows college, then department, pages. Course codes in those tables use a non-breaking space, which `HTMLText.plainText` already folds. |
| `Logic/Search` | `logic/search/SearchEngine.kt`, `CatalogIndex.kt` | Ported |
| `Logic/Schedule` generator, scoring, sampler, reasons, notices, blockers, ICS, calendar | `Schedule.kt`, `ScheduleEngine.kt`, `ScheduleScoring.kt`, `ScheduleSupport.kt`, `ScheduleExport.kt` | Ported |
| `Logic/Schedule/ScheduleAssistant` | `logic/nl/PreferencesParser.kt` | Ported without a language model |
| `Logic/DegreePlan` format, PDF, analysis, autofill, reordering, editing | `DegreePlan.kt`, `DegreePlanPdf.kt`, `DegreePlanReordering.kt`, `DegreePlanEditing.kt` | Ported |
| `Logic/DegreeAudit`, petition questions | `AuditEngine.kt`, `DegreePetitionQuestions.kt` | Ported |
| `Logic/DegreePlan` substitution editing, renumbering, note filters, substitute rows | `DegreePresentation.kt` | Ported |
| `Logic/NUpath` | `NUpathMatching` inside `DegreeAudit.kt` | Ported (13 requirements, limited areas, co-op note) |
| `Logic/Watchlist` | `logic/watchlist/Watchlist.kt` | Ported |
| `Logic/Rooms` | `logic/rooms/Rooms.kt` | Ported |
| `Logic/Professors` | `logic/professors/Professors.kt` | Ported |
| `Logic/WidgetSchedule` | `logic/widget/WidgetSchedule.kt` | Ported |
| `Logic/UserData`, plans, preferences | `logic/degree/UserData.kt`, Room `data/Store.kt` | Ported locally |
| `Logic/CloudSync` | None | Not ported |
| `Logic/Settings/LegalText` | `res/values/strings.xml`, Settings, `assets/legal/LICENSE.txt` | Ported. Disclaimer text is the unofficial / not affiliated wording. |
| `DesignSystem` | `ui/Theme.kt` Material 3, dynamic color | Ported in Material 3 (teal and copper seed, paper background) rather than a pixel copy of the Swift tokens |
| iOS SwiftUI screens | `ui/Screens.kt` | Ported as phone and tablet adaptive screens |
| Mac SwiftUI windows | same screens, `NavigationSuiteScaffold` | Partial. No separate Mac menu bar or multi-window. |
| Widgets extension | `widget/Widgets.kt`, manifest receivers | Ported |
| App Intents | `res/xml/shortcuts.xml` | Ported as shortcuts |
| Spotlight | `CourseAppSearch` | Ported as AndroidX AppSearch. See the feature row. |

## Tests

The table maps Swift suites to related Android coverage.

| Swift suite | Android |
| --- | --- |
| `CoreModelTests`, `BannerParserTests`, `SearchEngineTests` | `LogicTests` |
| `ScheduleGeneratorTests`, `ScheduleLogicTests` | `LogicTests` |
| Schedule pins, no-results actions, direct entry, move and swap persistence, undo | `CrnPinTests`, `ScheduleGridA11yTest`, `ScheduleRootTest`, `ScheduleUiStateTest` |
| `SchedulePreferencesTests` weight table, filters, ranking, reasons, sampler, summary, presets, lenient JSON, draft grounding, blockers, survey context, reorder bridge | `SchedulePreferencesTests` (`ScheduleScoringTests`, `SchedulePreferencesFilterTests`, `SchedulePreferencesRankingTests`, `ScheduleReasonTests`, `SchedulePreferencesModelTests`, `ScheduleDraftTests`, `ScheduleBlockerTests`, `SchedulePreferencesContextTests`, `ScheduleReorderBridgeTests`, `SchedulePreferencesCatalogTests`) |
| `DegreeRequirementsTests`, `DegreeNUpathTests`, `DegreeAuditMatchingTests` | `DegreeAuditTests` |
| `DegreePlanTests` parse, format, PDF round-trip, prerequisites, autofill | `LogicTests` |
| `ShellSupportTests` watchlist and rooms, preferences sentence, widgets, active term | `LogicTests` |
| `PrerequisiteDataTests` offering history, repositories, reordering, equivalences, title matcher, suggester, course-info store | `RemainingLogicTests`, `PortedSuiteTests` |
| `DegreeSubstitutionPresentationTests` | `RemainingLogicTests` |
| Calendar: one event per meeting, `DURATION` + `RRULE`, finals, permission denied | `ScheduleCalendarTests`, `ScheduleCalendarPermissionTest` |
| Catalog freshness and `CatalogBuilder.merge` | `CatalogCacheTests` |
| `ScheduleSupportTests`, `SchedulePlanActionsTests`, resolved-plan calendar events | `ScheduleSupportTests` |
| `CatalogSupportTests` day presets, browse text, popular subjects, professor notes, rooms wording | `CatalogAndDegreePresentationTests` |
| `DegreePlanMacSupportTests` reorder, summary, requirement listing | `CatalogAndDegreePresentationTests` |
| `DegreeNUpathTests` attribute repository | `CourseAttributeRepositoryTests` |
| Home disclaimer and search `CS 3000` | `AppUiTest` (Robolectric) and `AppInstrumentedTest` (emulator, UiAutomator) |

Not ported, or only partly covered:

- `CloudSyncTests` (CloudKit record merge, fingerprints, and account state). There is no CloudKit client. Local Room storage plus JSON export/import is the replacement. The merge rules were not reimplemented.
- `SchedulePreferencesTests` sentences that only an on-device Apple Intelligence model would fill. The deterministic parser covers the ported draft cases (times, bands, firmness, other languages, the block cap, and failure messages). It does not call a language model.
- `DegreePlanMacSupportTests` and `ShellSupportTests` cases that only assert Mac window and menu structure.
- `CatalogSupportTests` cases that only assert Apple file-presenter and LZFSE archive bytes. `CoreModelTests.catalogArchiveRoundTrip` is the same gap: the bundled catalog is gzip JSON, not an LZFSE archive.
- `CourseAppSearch` on the JVM cannot load AndroidX AppSearch’s native Icing library. On a device the APK loads it. The unit test accepts a quiet empty result when the library is missing.

`CourseAppSearchTest` checks that a missing Icing native library does not throw and does not invent hits. The library loads from the APK on a device; the JVM unit-test runner has no Android `liblog`.

Live Banner is used by Refresh this term, Refresh seats, Older terms, offering history, course-catalog lookup, and section-attribute lookup. Unit tests do not require the network. Schedule suggestions can use incomplete history. An unchecked season is shown as unknown, and an unavailable prerequisite lookup is reported separately.

The device test uses UiAutomator to check the home disclaimer and CS 3000 search. CI compiles that test and runs the JVM suite, including Robolectric. Running `connectedDebugAndroidTest` requires a device or emulator.

See [web SeatText parity](docs/PARITY.md) for Android and web seat display differences.

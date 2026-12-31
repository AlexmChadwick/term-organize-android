# Notice

**Term Organize for Android** is an unofficial Android app for searching Northeastern
University courses, building class schedules, planning degrees, and getting seat alerts.
It is a modified version of the iPhone, iPad and Mac app Term Organize.

Copyright (C) 2026 Term Organize contributors.
Settings offers the corresponding source at <https://github.com/AlexmChadwick/term-organize-android>.
The Apple apps it was ported from:
<https://github.com/AlexmChadwick/Northeastern-Term-Organize>.

This program is free software: you can redistribute it and/or modify it under the terms
of the GNU Affero General Public License as published by the Free Software Foundation,
version 3 (SPDX: `AGPL-3.0-only`).

This program is distributed in the hope that it will be useful, but **WITHOUT ANY
WARRANTY**; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A
PARTICULAR PURPOSE. See the GNU Affero General Public License for more details. The full
license text is in [`LICENSE`](LICENSE). The same text ships inside the app as
`assets/legal/LICENSE.txt`, and **Settings** displays it in full offline.

If you distribute this app you must make its complete corresponding source code available to
recipients under the same license (AGPL-3.0 §6). Settings shows the source address from
`LegalText.SOURCE_CODE_URL` (`app/src/main/java/app/termorganize/logic/rooms/Rooms.kt`). If you
distribute a modified build, change that address to where your source can be downloaded. Note
that app-store terms may impose restrictions that conflict with the AGPL; only the
copyright holders (including SearchNEU's) can grant an exception for their code.

## Based on SearchNEU

This app is a modified work based on **SearchNEU**, <https://github.com/sandboxnu/searchneu>,
Copyright (C) Sandbox at Northeastern University and the SearchNEU contributors, licensed
under the GNU Affero General Public License v3. Upstream revision consulted:
`3ffa0f2402054ffe1115178b92bb3b99da1bdcba` (2026-09-30).

The following parts were ported from SearchNEU's TypeScript sources to Swift and modified
on 2026-10-02 to 2026-10-05. Paths in the first column are in the Apple repository as of that
port. Each Swift file carries a notice naming its upstream source files, the upstream
copyright holder, the license, and the date and nature of the modification.

| Apple app file | Derived from (SearchNEU) | Modifications |
| --- | --- | --- |
| `NEUClassSearch/Core/Banner/BannerParsers.swift` | `packages/scraper/src/generate/steps/reqs.ts` (`parsePrereqs`, `parseCoreqs`), `packages/scraper/src/generate/steps/courseNames.ts` | Ported to Swift; tolerant of unknown subjects and score-less tests; college/department parsing added |
| `NEUClassSearch/Core/Banner/CatalogBuilder.swift` | `packages/scraper/src/generate/marshall.ts` (`arrangeCourses`) | Ported to Swift; merge logic for on-device refreshes added |
| `NEUClassSearch/Core/Banner/BannerClient.swift` | `packages/scraper/src/generate/endpoints.ts`, `packages/scraper/src/generate/fetch.ts`, `packages/scraper/src/generate/steps/sections.ts`, `packages/scraper/src/generate/steps/terms.ts`, `packages/scraper/src/generate/steps/campuses.ts` | Endpoint usage, cookie-pool and retry approach re-implemented with URLSession (smaller session pool); per-course live refresh, attribute lookups and course-detail merging added |
| `NEUClassSearch/Core/Banner/BannerModels.swift` | `packages/scraper/src/schemas/banner/*.ts`, `packages/scraper/src/generate/marshall.ts` (`parseMeetingTimes`) | Lenient Decodable models; meeting times converted to minutes after midnight and dates to ISO format |
| `NEUClassSearch/Core/Models/Requisite.swift` | `packages/scraper/src/types.ts`, `packages/scraper/src/generate/steps/reqs.ts` (`getAllPrereqsForSingleCourse`, `mergeSameConditionTypes`) | Requisite tree as a Swift enum; satisfaction checks, summary and compact Codable encoding added |
| `NEUClassSearch/Core/Models/TermCatalog.swift` | `packages/scraper/src/generate/steps/reqs.ts` (`populatePostReqs`) | `recomputePostreqs()` ported to Swift; postrequisites stored as a sorted course list |
| `Tools/CatalogSnapshot/main.swift` | `packages/scraper/src/generate/main.ts` | Same scrape flow, lower request concurrency, writes the app's catalog format |
| `NEUClassSearchiOS/Features/Course/RequisiteTreeView.swift` | `apps/searchneu/components/catalog/Requisites.tsx` | Reimplemented natively in SwiftUI |
| `NEUClassSearchMac/Catalog/MacRequisiteTreeView.swift` | `apps/searchneu/components/catalog/Requisites.tsx` | Reimplemented natively in SwiftUI for the Mac: courses are buttons that open course windows, with hover states and context menus |
| `NEUClassSearch/Logic/Schedule/ScheduleScoring.swift` | `apps/searchneu/lib/scheduler/binaryMeetingTime.ts`, `apps/searchneu/lib/scheduler/filters.ts` | Interval and measurement code ported to Swift (split out of the generator); scores weighted by the student's preferences added |
| `NEUClassSearch/Logic/Schedule/ScheduleGenerator.swift` | `apps/searchneu/lib/scheduler/generateSchedules.ts`, `apps/searchneu/lib/scheduler/binaryMeetingTime.ts`, `apps/searchneu/lib/scheduler/filters.ts` | Ported to Swift; odometer replaced by a depth-first search with forward checking, maximal optional-course combinations, scoring and sort options, sampling of very large search spaces |
| `NEUClassSearch/Logic/Watchlist/WatchlistComparison.swift` | `packages/scraper/src/update/main.ts` (seat-change rules) | Reimplemented as a pure function feeding on-device notifications instead of SMS |

The rest of the Apple app (SwiftUI interface, widgets, storage, notifications, rooms, calendar
export) is original work released under the same license. Some of it was designed after
SearchNEU's features (notably the on-device search in
`NEUClassSearch/Services/SearchEngine.swift`, cf.
`apps/searchneu/lib/catalog/use-catalog-search.ts`, the course page and the rooms page),
but these are independent implementations, not translations of SearchNEU's code. The Kotlin
files ported from the table above are listed under [Android port](#android-port-modified-version).

"SearchNEU" and "Sandbox" are names of their respective owners. This project is **not
affiliated with, endorsed by, or sponsored by Sandbox or Northeastern University**.

## Course data

Course, section, seat and instructor information is retrieved from Northeastern
University's public class search (<https://nubanner.neu.edu/StudentRegistrationSsb>), the
same source SearchNEU uses. Course titles, descriptions and other catalog content are
© Northeastern University. The bundled snapshots are
`app/src/main/assets/catalog/term-202710.json.gz` (Fall 2026, generated on 2026-10-03) and
`app/src/main/assets/catalog/term-202730.json.gz` (Spring 2027, view only, generated on 2026-10-20).
They include the instructor names that Northeastern publishes in its class search. The app
rejects email fields with surrounding whitespace. It keeps only addresses whose ASCII domain
is exactly `northeastern.edu` or `neu.edu`, ignoring case. Subdomains and trailing dots are
excluded. This data belongs to Northeastern University and is **not** covered by
this project's AGPL license grant. "Northeastern University" and "NUpath" are used only
descriptively; no Northeastern logos or other marks are included.

SearchNEU's separate cache repository (`sandboxnu/searchneu-cache`) was **not** used or
redistributed, because it does not carry a license.

The app fetches degree requirements for the selected program from Northeastern's current
public academic catalog (<https://catalog.northeastern.edu>) and evaluates them on the device.
The program requirement tables are not bundled. Follow Northeastern University's terms of
use for its class search and catalog data.

### Degree audit plans

The degree plan importer reads, and the exporter reproduces, the text layout of the PDF that
Northeastern's degree audit planner creates with *View Plan* (plan and program fields, “Completed
Courses”, semester headings and course lines, on A4 pages in Helvetica). Student name and ID headers are omitted. The layout was
reimplemented from a sample export; no code, templates or other material from the degree
audit system are included, and the PDF library that system uses is not used here (exports
are drawn by this project's own PDF writer). See the [README](README.md#instructor-emails-and-your-data)
for where imported plans are stored.

## Android port (modified version)

The app under `app/` is written in Kotlin with Jetpack Compose. It is the same AGPL-3.0-only
program, modified on 2026-10-13 to run on Android. The Apple sources are not included in this
tree.

The SearchNEU-derived logic listed above was ported again, from the Swift sources to Kotlin.
Paths are under `app/src/main/java/app/termorganize/`:

- `core/banner/Banner.kt` and `core/banner/BannerClient.kt`
- `core/model/Models.kt` and `core/model/Requisite.kt`
- `logic/schedule/Schedule.kt`, `logic/schedule/ScheduleEngine.kt` and `logic/schedule/ScheduleScoring.kt`
- `logic/watchlist/Watchlist.kt`
- the requisite tree in `ui/Screens.kt`

The modifications are the same in nature as the Swift port (Banner 9 session and search,
requisite tables, section assembly, conflict-free schedule search, and seat-open alerts),
adapted to Ktor, coroutines, and WorkManager.

Android-only changes:

- The bundled catalogs are gzip-compressed JSON, not LZFSE `.catalog` files. The Android Gradle
  Plugin may store them in the APK without the `.gz` suffix; the loader accepts either.
- Degree-plan PDFs are written and read by a small PDF 1.4 implementation in
  `logic/degree/DegreePlanPdf.kt` (Helvetica, the same line layout). UIKit and PDFKit are not used.
- Schedule descriptions are parsed on device by `logic/nl/PreferencesParser.kt`. Nothing in that
  sentence is sent to a model.
- Persistence is a Room JSON document plus export and import. CloudKit is not used.
- Home-screen widgets use Glance. Background seat checks use WorkManager.

## Third-party software

The release build includes these libraries. They keep their own licenses, are not part of
the AGPL grant, and are not derived from SearchNEU.

| Component | Copyright | License |
| --- | --- | --- |
| AndroidX (Compose, Activity, Lifecycle, Navigation, Room, WorkManager, Glance, DataStore, AppSearch, Core) | The Android Open Source Project | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) |
| Kotlin, kotlinx.coroutines, kotlinx.serialization, kotlinx-io, JetBrains Java Annotations | JetBrains s.r.o. and the Kotlin project | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) |
| Ktor | JetBrains s.r.o. | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) |
| OkHttp, Okio | Square, Inc. | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) |
| Guava ListenableFuture, AutoService annotations | Google LLC and the project authors | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) |
| JSpecify | The JSpecify Authors | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) |
| Protocol Buffers (inside AppSearch) | Google Inc. | [BSD-3-Clause](https://opensource.org/license/bsd-3-clause) |
| Protocol Buffers 4.28.2 (inside DataStore and Glance) | Google Inc. | [BSD-3-Clause](https://github.com/protocolbuffers/protobuf/blob/v28.2/LICENSE) |
| SLF4J API | QOS.ch Sarl | [MIT](https://opensource.org/license/mit) |
| Public Suffix List (inside OkHttp) | The Public Suffix List contributors | [MPL-2.0](https://mozilla.org/MPL/2.0/) |

Settings lists each component under **Open source licenses** and links to its license.
It displays the [SLF4J license](app/src/main/assets/legal/SLF4J.txt),
the Protocol Buffers notices for [AppSearch](app/src/main/assets/legal/PROTOBUF.txt)
and for [DataStore and Glance](app/src/main/assets/legal/PROTOBUF-4.28.2.txt), and the
[Public Suffix List notice](app/src/main/assets/legal/PUBLIC_SUFFIX_LIST.txt).

Settings offers the full [Apache License 2.0](app/src/main/assets/legal/APACHE-2.0.txt)
and [Mozilla Public License 2.0](app/src/main/assets/legal/MPL-2.0.txt) offline under
**Open source licenses**. The [bundled third-party notices](app/src/main/assets/legal/THIRD_PARTY_NOTICES.txt)
include upstream attributions for
[coroutines](https://github.com/Kotlin/kotlinx.coroutines/blob/1.10.2/license/NOTICE.txt),
[serialization](https://github.com/Kotlin/kotlinx.serialization/blob/v1.9.0/license/NOTICE.txt)
and [kotlinx-io](https://github.com/Kotlin/kotlinx-io/blob/0.7.0/NOTICE).
They also include the ThreeTen Backport and Boost texts for
[Kotlin standard library code](https://github.com/JetBrains/kotlin/blob/v2.2.20/license/README.md).
Libraries used only to build or test the app are not listed. SF Symbols and Apple frameworks are not used.

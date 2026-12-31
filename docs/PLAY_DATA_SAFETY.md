# Google Play Data safety draft for Term Organize 1.1.0

**Needs Alex.** This worksheet covers Android package `app.termorganize`, code 3. It has not been submitted. Term Organize is unofficial and is not affiliated with Northeastern University or Sandbox.

Use the [Data safety questionnaire and definitions](https://support.google.com/googleplay/android-developer/answer/10787469?hl=en) and [User Data policy](https://support.google.com/googleplay/android-developer/answer/10144311?hl=en). Review all versions distributed on Play, any SDK changes and the operators' actual handling of online requests before attesting. Unknown server logging is a reason to check, not evidence that processing is ephemeral.

## Proposed answers

| Question | Draft selection and basis |
| --- | --- |
| Does the app collect or share any listed data? | **Yes.** Public lookups send activity directly to Northeastern services. The developers run no account or analytics backend. |
| Is collected data encrypted in transit? | **Yes** for app requests. Banner and catalog URLs use HTTPS. Check redirects and the final dependency set before confirming. A file someone chooses to share is readable by its recipient. |
| Account creation and sign-in | **None.** No account or login, including third-party sign-in. Account deletion link is inapplicable. |
| Can users request deletion of collected data? | **No** developer deletion request service. Local storage can be cleared. No retention limit or deletion promise is known for third-party logs. Do not select automatic deletion within 90 days. |
| Independent security review or other certifications | **No** claim. |
| Ads, tracking and purposes | **No ads.** Select **App functionality** only for the rows below. No developer analytics, advertising ID, marketing, fraud scoring or account management in this build. |
| Privacy policy | [Text shipped in Settings](../app/src/main/assets/legal/PRIVACY.txt). Alex must approve the contact and provide a public, read-only URL for this same policy before submission. |

Treat Northeastern as a third party. Startup and background requests are automatic. Do not apply the user-initiated sharing exception to all requests simply because the data source is public.

| Play data type | Collected | Shared | Required or optional | Ephemeral | Reason and review point |
| --- | --- | --- | --- | --- | --- |
| App activity / App interactions | Yes | Yes | Required | No | On startup the app requests available terms. It also requests specific terms, courses, sections and program pages as people use the app. There is no global off switch for the startup request. |
| App activity / In-app search history | Yes | Yes | Optional | No | Conservative selection for live subject, course number and section queries. Free text typed into local search and the stored recent-search list are not sent. Confirm the classification of selected lookup keys with Alex. |
| App activity / Other user-generated content | Yes | Yes | Optional | No | Individual course codes can be derived from completed and planned courses or watches. Degree lookups can start on viewing a plan. No plan file, student field, grade or completion flag is needed by the endpoints. Confirm whether these keys are fully covered by the previous rows. |
| Device or other IDs | Review | Review | Review | Review | Banner issues search-session cookies that the app returns during requests. No persistent tracking identifier is set by the app. Confirm cookie scope and network log use. If linked to a device, browser or app instance, declare collection and sharing for app functionality, with no ephemeral claim unless retention is confirmed. |
| Calendar / Calendar events | Review | Review | Optional | Review | Direct export lists visible writable calendars by account and name. The user selects one and confirms before insertion. The calendar provider may sync events or expose them to other people. Confirm treatment of this transfer and shared calendars before answering. |

**Remaining types default to No** under the assumptions below. In particular, the code does not request physical location, contacts, photos, microphone, health, payment or advertising data. IP addresses are visible to the destination. Verify how IPs are used, including any location inference. A room on a schedule is not a measurement of the phone's location.

## What was checked

Source paths below are relative to `app/src/main/java/app/termorganize/`.

- `ui/AppModel.kt`, `ui/Screens.kt`, `core/banner/BannerClient.kt` and `work/SeatWorker.kt` show the live flows. A term list is requested at startup. Subject, number, CRN and term go to `nubanner.neu.edu`. Degree history and details can query these identifiers for imported courses. Checks default on for watched courses and can continue with notifications disabled. Program paths go to `catalog.northeastern.edu`.
- `data/Store.kt`, `logic/degree/UserData.kt` and `logic/search/CourseAppSearch.kt` store plans, preferences, recent activity and catalog indexes locally. Widgets and notifications may display course information. No developer upload of contact information, student IDs, PDF or JSON contents, local query text, crash reports or diagnostics was found. The parser skips student name and ID headers. Plan names and free text can still contain personal details. Android backup and device transfer are enabled in the manifest. Confirm the system backup treatment separately.
- `MainActivity.kt` and `ui/AppModel.kt` handle selected documents, calendar files, PDFs, PNGs, JSON and clipboard actions. The app ignores legacy student name, student ID and source path fields when reading JSON. It omits those fields from JSON and PDF exports. The receiving app can retain a copy. `logic/schedule/ScheduleExport.kt` reads calendar IDs, account and calendar names, visibility and access levels. It rechecks the chosen destination before writing class times, locations, CRNs and instructor names when available. It does not read existing appointments.
- For files and documents, personal info and images, the draft excludes local processing and assumes explicit sends to a chosen recipient qualify for the user-initiated sharing exception. Check the contents of PDF and JSON exports before relying on it. Calendar events remain under review separately. The app opens an external browser for license links, source and a professor search that includes the instructor's name. It does not embed an analytics WebView.
- Review the merged release manifest, SDK list, backup settings, network destinations, exports and final store text using the [release checklist](RELEASE_CHECKLIST.md). Revisit these selections if the pending privacy, calendar or seat-alert changes land. Never use a real student's records for review.

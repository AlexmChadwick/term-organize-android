# Android release decisions

Term Organize is unofficial and is not affiliated with Northeastern University or Sandbox.

This brief is for the owner. It records published facts as of 31 December 2026. It does not buy an account, create a signing key, or change any pull request branch. Prices, tester counts, and store rules can change. Recheck the cited pages before acting.

## What this repository already has

- There is no store listing. The README says to build an APK and install it yourself. Version is 1.1.0, `versionCode` 2. Source: `README.md`.
- `applicationId` is `app.termorganize`. `minSdk` 26, `targetSdk` 36, `compileSdk` 36. Source: `app/build.gradle.kts`.
- Release signing reads `ANDROID_KEYSTORE_PATH`, `ANDROID_KEYSTORE_PASSWORD`, `ANDROID_KEY_ALIAS`, and `ANDROID_KEY_PASSWORD`. If those are missing, the release build is signed with the debug keystore. No keystore is stored in the repository. Source: `app/build.gradle.kts`, `README.md`.
- `.github/workflows/release.yml` runs on `v*` tags, builds a signed APK and AAB, refuses a debug certificate, writes `SHA256SUMS`, and opens a draft GitHub release. It expects secrets `ANDROID_KEYSTORE_BASE64`, `ANDROID_KEYSTORE_PASSWORD`, `ANDROID_KEY_PASSWORD`, and `ANDROID_KEY_ALIAS`.
- `.github/workflows/ci.yml` runs tests, lint, and `assembleDebug`, and uploads a debug APK. It does not sign a release.
- There is no `fastlane/` metadata tree, no privacy policy file, and no Play or F-Droid listing assets in this repository.
- Manifest permissions are `INTERNET`, `POST_NOTIFICATIONS`, `READ_CALENDAR`, and `WRITE_CALENDAR`. `android:allowBackup="true"`. Source: `app/src/main/AndroidManifest.xml`.
- The launcher name is `Term Organize`. The in-app disclaimer says the app is unofficial and not affiliated with Northeastern or Sandbox. Source: `app/src/main/res/values/strings.xml`.
- `LegalText.SOURCE_CODE_URL` is `https://github.com/AlexmChadwick/Northeastern-Term-Organize`, the Apple repository, not this Android repository. Source: `app/src/main/java/app/termorganize/logic/rooms/Rooms.kt`, `NOTICE.md`.
- Settings already show the AGPL notice, the SearchNEU credit, and Apache-2.0 notices for AndroidX, Kotlin, Ktor, and OkHttp. There is no in-app privacy policy link.
- Live requests go to `https://nubanner.neu.edu/StudentRegistrationSsb/ssb/` and `https://catalog.northeastern.edu/`. A professor page can open a Rate My Professors search URL. Sources: `BannerClient.kt`, `ProgramCatalog.kt`, `Professors.kt`.
- Plans, searches, and the watchlist stay in a Room document on the device. A degree-plan PDF can keep a student name and student ID in that local document. Source: `README.md`.
- The public history of this repository starts on 13 October 2026.

## 1. Google Play

### Account cost and account type

Play Console registration has a US$25 one-time fee. Google may require a government ID and a credit card in the same legal name. A failed identity check does not refund the fee. The registrant must be at least 18. Source: [Get started with Play Console](https://support.google.com/googleplay/android-developer/answer/6112435?hl=en).

There are two account types. A personal account is for a student, hobbyist, or individual developer. An organization account is for a business or organization and requires a D-U-N-S number. Source: [Choose a developer account type](https://support.google.com/googleplay/android-developer/answer/13634885?hl=en).

Personal accounts must complete app testing before public distribution, and must verify access to a real Android device with the Play Console mobile app. Source: [Get started with Play Console](https://support.google.com/googleplay/android-developer/answer/6112435?hl=en). Device verification started in early 2024 for new personal accounts. Source: [Device verification requirements](https://support.google.com/googleplay/android-developer/answer/14316361?hl=en).

### New personal-account testing requirement

Personal accounts created after 13 November 2023 must run a closed test with at least 12 testers opted in continuously for at least 14 days, then apply for production access. Meeting the tester count is eligibility to apply, not approval. Google says review usually takes seven days or less. Production and pre-registration stay disabled until the requirement is met. Internal testing is optional. Source: [App testing requirements for new personal developer accounts](https://support.google.com/googleplay/android-developer/answer/14151465?hl=en).

Older writeups that still say 20 testers do not match this current Help page. Use 12 testers and 14 days unless Google changes the page.

Whether a new organization account is exempt is **uncertain**. The testing page describes the rule for personal accounts created after 13 November 2023. It does not say that every organization account is exempt.

### Publishing format and target API

New apps on Google Play must publish an Android App Bundle. Source: [About Android App Bundles](https://developer.android.com/guide/app-bundle). This repository already builds an AAB in `release.yml`.

Starting 31 August 2026, new apps and updates must target Android 16 (API level 36) or higher. This app already sets `targetSdk = 36`. Source: [Target API level requirements](https://support.google.com/googleplay/android-developer/answer/11926878?hl=en), `app/build.gradle.kts`.

### Privacy policy and Data safety form

Every app on Google Play needs a privacy policy link in Play Console and a privacy policy link or text inside the app, including apps that do not access personal or sensitive data. The policy must be on a public, non-geofenced URL, not a PDF. Source: [User Data](https://support.google.com/googleplay/android-developer/answer/10144311?hl=en), [Prepare your app for review](https://support.google.com/googleplay/android-developer/answer/9859455?hl=en).

All developers with an app on closed, open, or production tracks must complete the Data safety form. Internal-testing-only apps are exempt. Apps that collect no user data must still complete the form and provide a privacy policy. "Collect" means transmitting data off the device, including by libraries. On-device processing that never leaves the device does not need to be declared as collected. Source: [Provide information for Google Play's Data safety section](https://support.google.com/googleplay/android-developer/answer/10787469?hl=en).

This repository has no privacy policy URL today.

Facts that the form has to match:

- The app has no Term Organize account and no analytics SDK in `app/build.gradle.kts`.
- Search, schedule, degree plan, and watchlist records stay on the device unless the user exports them. Source: `README.md`.
- Refresh, seat checks, offering history, and catalog loads send course, term, CRN, or program identifiers to Northeastern hosts. Those requests leave the device. Whether Play treats them as collected "App activity" or similar is **uncertain** until the form is filled against the current data-type list.
- `allowBackup="true"` and there is no backup-rules file. Auto Backup can upload app files to the user's Google Drive. Source: [Back up user data with Auto Backup](https://developer.android.com/identity/data/autobackup). Whether that counts as collection or sharing on the Data safety form is **uncertain**. A degree-plan PDF can contain a student name and ID, so backup scope matters.
- Calendar insert writes events into the device calendar after the user asks. User-initiated transfers that the user reasonably expects may be excluded from "sharing". Source: [Data safety section](https://support.google.com/googleplay/android-developer/answer/10787469?hl=en). Confirm that exception against the calendar path before declaring "no sharing".
- Opening Rate My Professors sends the professor name in a browser URL. Whether that is in-app collection or ordinary web navigation is **uncertain**.

Do not invent a "no data collected" answer until those paths are reviewed.

### AGPL on Google Play

The Developer Distribution Agreement effective 15 September 2025 does not name the GPL or AGPL. It requires the developer to hold the rights needed to distribute the product, including third-party material. It lets the developer include a EULA, and says that if the EULA conflicts with the agreement, the agreement supersedes the EULA. Source: [Google Play Developer Distribution Agreement](https://play.google/intl/en-us/developer-distribution-agreement.html), sections 5.3, 11.1, and 11.2.

AGPL-3.0 requires Appropriate Legal Notices in an interactive UI, and conveyance of Corresponding Source when object code is conveyed. A modified version that supports remote network interaction must offer Corresponding Source to those remote users. Sources: [AGPL-3.0](https://opensource.org/license/agpl-3-0), sections 0, 5, 6, and 13. SPDX identifier: [AGPL-3.0-only](https://spdx.org/licenses/AGPL-3.0-only.html).

`NOTICE.md` already says store terms may conflict with the AGPL, and that only the copyright holders, including SearchNEU's, can grant an exception.

Whether Play's default user license, family sharing, or the "agreement supersedes the EULA" sentence would block AGPL rights is **uncertain**. This brief is not a legal opinion. SearchNEU's holders have not been recorded here as granting a Play exception.

Before any Play listing, point the in-app source offer at the Android source that matches the uploaded build. The current URL is the Apple repository.

Play impersonation and trademark rules are in the naming section below.

## 2. F-Droid

### Inclusion policy

Main-repo apps must be FLOSS under DFSG, FSF, GNU, or OSI standards. AGPL is in that set. Proprietary tracking or ads libraries, including Play Services, Firebase, and Crashlytics, are forbidden. The build must use a FLOSS toolchain. F-Droid rebuilds from public source. Apps must not infringe trademarks. Duplicate application IDs that match another domain are rejected. Undisclosed anti-features cause rejection. Source: [Inclusion Policy](https://f-droid.org/docs/Inclusion_Policy/).

The same policy says an app should have been in public development for at least 6 months, unless it already has users, the author maintains other F-Droid apps, or it is event-only. This Android repository's public history starts on 13 October 2026, so on 31 December 2026 that 6-month mark has not been reached. Whether F-Droid would count the Apple repository's earlier history is **uncertain**.

F-Droid also advises an application ID based on a domain the developer owns. `app.termorganize` implies `termorganize.app`. Whether the owner controls that domain is **uncertain**.

### Anti-features

Anti-features are labels, not automatic bans. Current labels include Ads, Tracking, Non-Free Network Services, Tethered Network Services, Non-Free Dependencies, and Non-Free Assets. Tracking includes update checks or crash reports that are not opt-in. Non-Free Network Services applies when an app promotes or depends entirely on a proprietary network service. Tethered Network Services applies when the app depends entirely on one service instance that is not easy to replace. Source: [Anti-Features](https://f-droid.org/docs/Anti-Features/).

This app has no ads or analytics library in the Gradle file. It does contact Northeastern Banner and the academic catalog, and it can open Rate My Professors. Bundled catalogs let search work offline, so the app does not depend entirely on the network. Whether reviewers would still apply Non-Free Network Services or Tethered Network Services is **uncertain**.

`androidx.appsearch:appsearch-platform-storage` is in the dependency list. The search helper uses local storage, and on API 31+ it also opens platform storage. Source: `CourseAppSearch.kt`. F-Droid says Google Play Services libraries are not allowed, and that some Google APIs that ship on the device are a separate case. Source: [FAQ - App Developers](https://f-droid.org/docs/FAQ_-_App_Developers/). Whether platform AppSearch is accepted is **uncertain**.

### Reproducible builds

Reproducible builds are not required. F-Droid treats them as best practice. If the upstream APK matches the F-Droid rebuild, F-Droid can publish the developer-signed APK. Otherwise F-Droid signs with its own key, and users cannot update between F-Droid and a differently signed GitHub or Play build without uninstalling. Sources: [FAQ - App Developers](https://f-droid.org/docs/FAQ_-_App_Developers/), [Reproducible Builds](https://f-droid.org/docs/Reproducible_Builds/), [Submitting to F-Droid Quick Start Guide](https://f-droid.org/docs/Submitting_to_F-Droid_Quick_Start_Guide/).

The quick start also recommends setting up reproducible signing for new apps, because Android will not update an installed app with a different signing key.

### What this repository would need

1. A public tagged release whose `versionName` and `versionCode` match the tag. Source: [FAQ - App Developers](https://f-droid.org/docs/FAQ_-_App_Developers/).
2. Fastlane-style metadata in the app repository: short description, full description, icon, phone screenshots, and a changelog named for the `versionCode`. Source: [Quick Start Guide](https://f-droid.org/docs/Submitting_to_F-Droid_Quick_Start_Guide/).
3. Confirmation that every dependency can be built from source or taken from an allowed Maven repository, and that no proprietary SDK is required. Source: [Inclusion Policy](https://f-droid.org/docs/Inclusion_Policy/).
4. A merge request to [fdroiddata](https://gitlab.com/fdroid/fdroiddata) with `metadata/app.termorganize.yml`, after `fdroid lint` and a test build.
5. A decision on signing: F-Droid key only, or a reproducible build that keeps the owner's key.
6. An in-app source URL that points at this Android repository.

F-Droid inclusion is discretionary. Acceptance is **uncertain** until reviewers finish.

## 3. GitHub APK releases

GitHub Releases attach binary assets to a Git tag. Anyone with read access can download them. Each asset must be under 2 GiB. Source: [About releases](https://docs.github.com/en/repositories/releasing-projects-on-github/about-releases).

Android can install an APK from outside a first-party store only after the user allows installs from that source. On Android 8.0 and higher, that is the per-app "Install unknown apps" setting. Source: [Publish your app](https://developer.android.com/studio/publish).

This path needs no store account and no fee. `release.yml` already drafts a signed APK, AAB, and checksums. The draft notes currently say the build is for download testing and is not a published release.

GitHub does not review the listing for Play policy, and it does not re-sign the APK. The owner remains responsible for the AGPL source offer, `LICENSE`, and `NOTICE.md`.

A debug-signed APK must not be published. The release workflow already fails if `apksigner` reports `CN=Android Debug`.

## 4. App signing key custody

Android requires every installed APK to be signed. An update must use the same signing key as the installed app. Source: [Sign your app](https://developer.android.com/studio/publish/app-signing).

Play App Signing is required for new Play apps, because new apps publish as app bundles. The developer keeps an upload key. Google holds the app signing key and signs the APKs that users install. A lost upload key can be reset. A self-managed app signing key that is lost cannot be reset. New apps are enrolled with Google-generated keys by default. Source: [Use Play App Signing](https://support.google.com/googleplay/android-developer/answer/9842756?hl=en), [Sign your app](https://developer.android.com/studio/publish/app-signing).

If the same signing key must work on Play and on GitHub or F-Droid, Android's signing guide says to provide your own app signing key to Play App Signing instead of letting Google generate one. Source: [Sign your app](https://developer.android.com/studio/publish/app-signing). Play's Help page also says a developer can download a Google-signed universal APK for other stores, or upload a copy of a self-managed key. Source: [Use Play App Signing](https://support.google.com/googleplay/android-developer/answer/9842756?hl=en).

Recommended custody for this project:

- Create one long-lived release keystore offline. Keep at least two encrypted backups, offline, with the passwords stored separately.
- Put only CI secrets in GitHub. Do not commit the keystore.
- Use that key for GitHub APKs. If F-Droid later publishes a reproducible build, give F-Droid the matching signed APK and `AllowedAPKSigningKeys`. If F-Droid signs with its own key, treat F-Droid installs as a separate signing identity.
- If Play is used later, decide before the first Play upload whether Google generates the Play signing key or receives a copy of the owner key. Changing that after release is constrained. Source: [Use Play App Signing](https://support.google.com/googleplay/android-developer/answer/9842756?hl=en).

The current workflow expects a PKCS12 file decoded from `ANDROID_KEYSTORE_BASE64`. That matches a self-held upload or release key. It does not create the key.

## 5. Unofficial naming and Northeastern marks, all ports

Northeastern prohibits unauthorized use of its name, logo, seal, and other identifiers for marketing or promotional purposes. The seal may not be used by any other organization. Logo use needs advance approval from Marketing and Communications. Source: [Policy on Endorsements and Use of University Identifiers](https://policies.northeastern.edu/policy116/). The Office of the General Counsel says third parties generally are not allowed to use the university name or logos. Source: [Intellectual Property](https://generalcounsel.northeastern.edu/intellectual-property/).

Whether a descriptive sentence such as "course search for Northeastern University" is allowed without a license is **uncertain**. Nominative use is a legal question, not a store-policy guarantee. Ask counsel, or ask `brand@northeastern.edu`, before a public store listing.

Store rules that apply across ports:

- Google Play forbids impersonation and titles or icons that imply an unauthorized relationship. It also forbids trademark use that is likely to confuse users about source. Sources: [Impersonation](https://support.google.com/googleplay/android-developer/answer/9888374?hl=en), [Intellectual Property](https://support.google.com/googleplay/android-developer/answer/9888072?hl=en).
- F-Droid requires apps not to infringe trademarks and to obtain needed permissions. Source: [Inclusion Policy](https://f-droid.org/docs/Inclusion_Policy/).
- Flathub rejects names or icons that violate trademarks or imply official affiliation. A third-party client cannot use the vendor name in the app name. Source: [Flathub requirements](https://docs.flathub.org/docs/for-app-authors/requirements).
- Microsoft Store policy 10.1.1 says a product must not claim to be from a company or other entity without permission, and must not mislead customers about its relationship to other products. Policy 11.2 requires metadata content to be original, licensed, or otherwise permitted. Source: [Microsoft Store Policies](https://learn.microsoft.com/windows/apps/publish/store-policies).
- Fedora packagers are told to use trademarks only in a non-ambiguous way, and to leave the trademark out when users might think the package is the trademarked item. Source: [Fedora Packaging Guidelines](https://docs.fedoraproject.org/en-US/packaging-guidelines/).

Current naming facts:

- Android launcher name is `Term Organize`. The application ID is `app.termorganize`. The disclaimer is in the app, not in the launcher name.
- Linux desktop `GenericName` is `Northeastern term planner`. Keywords include `Northeastern` and `NUpath`. The metainfo summary is `Unofficial Northeastern course search and term planner`. The app ID is `org.termorganize.TermOrganize`. Source: Linux `packaging/`.
- Windows `DisplayName` is `Term Organize`. The manifest description says `Unofficial Northeastern course search...`. Source: Windows `Package.appxmanifest`.
- No port in these repositories ships a Northeastern seal, wordmark, or husky logo. The Linux icon is an original calendar drawing.

Safer listing pattern for every store: keep the product name `Term Organize`; say "unofficial" and "not affiliated with Northeastern University or Sandbox" in the first lines of the description; do not use Northeastern colors as a brand claim; do not put "Northeastern", "NUpath", "Husky", or "official" in the title or icon; do not use `neu.edu` or `northeastern.edu` as the application ID or Flathub ID.

`neuclasssearch://` is already registered as a URL scheme on Android and Linux. Whether that scheme implies a Northeastern product is **uncertain**.

## Recommended path

Publish a signed GitHub APK first. That uses the release workflow already in this repository, needs no store account, and keeps the owner in control of the signing key.

Prepare F-Droid next, after the 6-month public-history question is answered, fastlane metadata exists, and the source URL points at this repository. Treat anti-feature labels and platform AppSearch as review risks, not as known blockers.

Leave Google Play closed until there is a privacy policy URL, a reviewed Data safety declaration, a Play signing-key decision, 12 closed testers if the account is a new personal account, and a trademark-safe listing. Do not pay the US$25 fee until those items are ready.

## Exact steps for the owner

These steps are for the owner. This branch does not perform them.

1. Create the release keystore offline. Store two encrypted backups. Add the four GitHub Actions secrets that `release.yml` already expects.
2. Change `LegalText.SOURCE_CODE_URL` to `https://github.com/AlexmChadwick/term-organize-android`, and make the same correction in `NOTICE.md`.
3. Write a public privacy policy that matches the real network, backup, calendar, and PDF paths. Link it from Settings before any Play submission.
4. Decide whether `allowBackup` should stay true, and add backup rules if student name or ID must not leave the device.
5. Tag a version, let `release.yml` draft the APK and AAB, verify the certificate is not the debug certificate, then publish the GitHub release.
6. Keep the GitHub listing title as `Term Organize`, with the unofficial disclaimer in the release notes.
7. After the public-history and domain questions are answered, add fastlane metadata and open an fdroiddata merge request only if F-Droid distribution is still wanted.
8. Open a Play Console account only after steps 1 through 4 are done. If the account is personal and new, plan the 12-tester, 14-day closed test and device verification before production.
9. Before the first Play upload, choose Google-generated Play signing or upload of the owner key, based on whether Play installs must update GitHub installs.
10. Do not submit Play, F-Droid, or any other store listing that uses Northeastern marks in the title or icon, or that omits the unofficial disclaimer.

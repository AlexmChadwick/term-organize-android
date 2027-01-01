// Copyright (C) 2026 Term Organize contributors.
// SPDX-License-Identifier: AGPL-3.0-only

package app.termorganize

import android.content.Intent
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasAnySibling
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import app.termorganize.core.banner.FakeBannerRule
import app.termorganize.logic.rooms.LegalText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File
import java.security.MessageDigest

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = TermOrganizeApp::class)
class LegalNoticesTest {
    @get:Rule(order = 0) val banner = FakeBannerRule()
    @get:Rule(order = 1) val rule = createAndroidComposeRule<MainActivity>()

    private fun openSettings() {
        rule.waitUntil(timeoutMillis = 60_000) {
            rule.onAllNodes(hasText("Search the catalog")).fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNodeWithText("More").performClick()
        rule.onNodeWithText("Settings and legal").performClick()
        rule.waitUntil(timeoutMillis = 10_000) {
            rule.onAllNodes(hasText("Read GNU AGPL-3.0-only offline")).fetchSemanticsNodes().isNotEmpty()
        }
    }

    private fun asset(name: String, sha256: String): String {
        val bytes = rule.activity.assets.open("legal/$name").use { it.readBytes() }
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
        assertEquals(name, sha256, digest)
        return bytes.decodeToString()
    }

    @Test fun sourceButtonOpensTheAndroidRepository() {
        openSettings()
        rule.onNodeWithText("View source code").performScrollTo().performClick()
        val intent = shadowOf(rule.activity.application).nextStartedActivity
        val repository = "https://github.com/AlexmChadwick/term-organize-android"
        assertEquals(Intent.ACTION_VIEW, intent.action)
        assertEquals(repository, intent.dataString)
        assertEquals(repository, LegalText.SOURCE_CODE_URL)
        assertTrue(File("../NOTICE.md").readText().contains("Settings offers the corresponding source at <$repository>"))
    }

    @Test fun settingsDisplaysEachCompleteThirdPartyNotice() {
        openSettings()
        val notices = mapOf(
            "SLF4J API" to asset("SLF4J.txt", "08e409f3073001609bdad599a9903ca900ae545506a0c811fcc909bc97cd2e44"),
            "Protocol Buffers (in AppSearch)" to
                asset("PROTOBUF.txt", "be0f8a47e4b8a7b909636b49866afed101865fdf7730585bbce06a2128867925"),
            "Protocol Buffers (in DataStore and Glance)" to
                asset("PROTOBUF-4.28.2.txt", "6e5e117324afd944dcf67f36cf329843bc1a92229a8cd9bb573d7a83130fea7d"),
            "Public Suffix List (in OkHttp)" to
                asset("PUBLIC_SUFFIX_LIST.txt", "8a9c58fbded5ea3474315e4a9824ca8b1486098a1a03e897e0b19419d5e1876a"),
        )
        for ((component, text) in notices) {
            rule.onNodeWithText(text.trimEnd()).assert(hasAnySibling(hasText(component)))
                .performScrollTo().assertIsDisplayed()
        }
    }

    @Test fun completeAgplApacheAndMozillaLicensesAreBundled() {
        val agpl = asset("LICENSE.txt", "0d96a4ff68ad6d4b6f1f30f713b18d5184912ba8dd389f86aa7710db079abcb0")
        assertEquals(File("../LICENSE").readText(), agpl)
        asset("APACHE-2.0.txt", "cfc7749b96f63bd31c3c42b5c471bf756814053e847c10f3eb003417bc523d30")
        asset("MPL-2.0.txt", "1f256ecad192880510e84ad60474eab7589218784b9a50bc7ceee34c2b91f1d5")
    }

    @Test fun settingsIncludesAdditionalAttributions() {
        val notices = rule.activity.assets.open("legal/THIRD_PARTY_NOTICES.txt").bufferedReader().use { it.readText() }
        assertTrue(notices.contains("Copyright 2016-2025 JetBrains s.r.o and contributors"))
        assertTrue(notices.contains("JetBrains Java Annotations: JetBrains s.r.o."))
        assertTrue(notices.contains("kotlinx.serialization library."))
        assertTrue(notices.contains("kotlinx-io library."))
        assertTrue(notices.contains("Stephen Colebourne & Michael Nascimento Santos"))
        assertTrue(notices.contains("Boost Software License - Version 1.0"))
        openSettings()
        rule.onNodeWithText("Read additional third-party notices offline").performScrollTo().performClick()
        rule.onNodeWithText("Kotlin collections: Derived from GWT", substring = true).assertExists()
    }

    @Test fun licenseHeadingsAndButtonsIdentifyEachComponent() {
        openSettings()
        val heading = SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading)
        val button = SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button)
        rule.onNodeWithText("Open source licenses").assert(heading)
        val components = mapOf(
            "AndroidX (Compose, Activity, Lifecycle, Navigation, Room, WorkManager, Glance, DataStore, AppSearch, Core)" to "Apache License 2.0",
            "Kotlin, kotlinx.coroutines, kotlinx.serialization, kotlinx-io, and JetBrains Java Annotations" to "Apache License 2.0",
            "Ktor" to "Apache License 2.0",
            "OkHttp and Okio" to "Apache License 2.0",
            "Guava ListenableFuture and AutoService annotations" to "Apache License 2.0",
            "JSpecify" to "Apache License 2.0",
            "Protocol Buffers (in AppSearch)" to "BSD 3-Clause License",
            "Protocol Buffers (in DataStore and Glance)" to "BSD 3-Clause License",
            "SLF4J API" to "MIT License",
            "Public Suffix List (in OkHttp)" to "Mozilla Public License 2.0",
        )
        for ((name, license) in components) {
            rule.onNodeWithText(name).assert(heading).performScrollTo().assertIsDisplayed()
            rule.onNodeWithContentDescription("$license for $name")
                .assert(button).assertHasClickAction().assertTextEquals(license)
        }
    }

    @Test fun noticeCreditsJetBrainsJavaAnnotationsUnderApache() {
        val kotlinCredit = File("../NOTICE.md").readLines().single { it.startsWith("| Kotlin,") }
        assertTrue(kotlinCredit.contains("JetBrains Java Annotations"))
        assertTrue(kotlinCredit.contains("Apache-2.0"))
    }
}

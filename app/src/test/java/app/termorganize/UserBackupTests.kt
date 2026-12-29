// Copyright (C) 2026 Term Organize contributors.
// SPDX-License-Identifier: AGPL-3.0-only

package app.termorganize

import app.termorganize.core.model.AppJson
import app.termorganize.core.model.CourseKey
import app.termorganize.core.model.DaySet
import app.termorganize.data.UserBackup
import app.termorganize.logic.degree.*
import app.termorganize.logic.schedule.*
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UserBackupTests {
    private val key = CourseKey("TEST", "1001")
    private val term = "202710"
    private val timestamp = 1_800_000_000_123L

    /** A complete export with some sections replaced by raw JSON. */
    private fun export(vararg sections: Pair<String, String>): String {
        val root = AppJson.user.parseToJsonElement(UserBackup.encode(UserData())).jsonObject
        return JsonObject(root + sections.associate { (name, json) -> name to AppJson.user.parseToJsonElement(json) }).toString()
    }

    private fun exportWithPreferences(json: String) =
        export("plans" to """[{"id":"p","name":"Plan","termCode":"202710","preferences":$json}]""")

    private fun roundTrip(data: UserData) {
        val text = UserBackup.encode(data)
        val restored = UserBackup.decode(text)
        assertEquals(data, restored)
        assertEquals(data, UserBackup.decodeForImport(text))
        assertEquals(data, UserJson.decode(text))
        assertEquals(data, UserBackup.decode(UserBackup.encode(restored)))
    }

    @Test fun emptyBackupWritesDefaultsAndOmitsNullPreferences() {
        val data = UserData()
        roundTrip(data)
        val root = AppJson.user.parseToJsonElement(UserBackup.encode(data)).jsonObject
        assertEquals("2", root["version"].toString())
        assertEquals("[]", root["plans"].toString())
        assertFalse("selectedTermCode" in root.getValue("preferences").jsonObject)
    }

    @Test fun fullBackupKeepsRepeatedRowsChoicesAndWatchState() {
        val crns = listOf("00123", "00456")
        val schedule = SchedulePlan(
            id = "schedule", name = "Lab \"A\"\n秋", termCode = term, isPrimary = true,
            courses = listOf(
                PlanCourse(key, false, setOf("00789", "00790"), 7, crns.first(), 2.5, 1.0, 4.0),
                PlanCourse(key, crn = crns.last()),
            ),
            selectedCRNs = crns, favoriteCombinations = listOf(crns, crns.reversed()),
            filters = ScheduleFilters(540, 960, DaySet(4), includeOnline = false, minSeats = 2),
            preferences = SchedulePreferences(
                timeOfDay = mapOf(TimeBand.MORNING to TimePreference.PREFER),
                daysOff = DaySet(8), maxClassesPerDay = 3,
            ),
            createdAt = timestamp, updatedAt = timestamp + 1,
        )
        val degree = DegreePlan(
            id = "degree", name = "Example", program = "Testing", isPrimary = true,
            completed = listOf(DegreePlanCourse(id = "transfer", label = "Elective", credits = 3.0)),
            terms = PlanSeason.entries.map { season ->
                DegreePlanTerm(season.name, season, 2027, crns.map {
                    DegreePlanCourse.of(key, "Lab", 2.5, id = "$season-$it", crn = it, creditLow = 1.0, creditHigh = 4.0)
                })
            },
            catalogYear = 2026, catalogProgramPath = "example", catalogProgramTitle = "Example",
            concentrationID = "track", printedAt = timestamp, importedFrom = "example.pdf",
            substitutions = listOf(
                SubstitutionChange.Waive,
                SubstitutionChange.CountCourse(key, "FALL-00123"),
                SubstitutionChange.Replace(RequirementReplacement(count = 1, courseNumbers = CourseNumberLimit.AnyNumber)),
                SubstitutionChange.Replace(RequirementReplacement(hours = 3.5, courseNumbers = CourseNumberLimit.AtLeast(1000))),
                SubstitutionChange.Replace(RequirementReplacement(courses = listOf(key), courseNumbers = CourseNumberLimit.SameAsRequirement)),
            ).mapIndexed { i, change ->
                RequirementSubstitution("sub$i", "rule$i", "Test", change, "Note", timestamp, timestamp)
            },
            courseEquivalences = listOf(CourseEquivalence("eq", key, CourseKey("TEST", "1002"), "New number")),
            createdAt = timestamp, updatedAt = timestamp + 2,
        )
        roundTrip(UserData(
            preferences = AppPreferences(term, "Online", true, true, false, false, 7, 22, false, "dark"),
            saved = listOf(SavedCourse(key, term, timestamp)),
            recents = listOf(RecentCourse(key, term, timestamp), RecentCourse(key, "202730", timestamp + 1)),
            plans = listOf(schedule), degreePlans = listOf(degree),
            watchlist = listOf(WatchItem(term, crns.first(), key, "Lab", "01", timestamp, 0, 2, 25, timestamp + 1, true, timestamp + 2)),
            searchHistory = listOf("café", "lab\tA", "café", "a\\b"),
        ))
    }

    @Test fun sparseLegacyRowsGetStableIdsAndDefaultsAfterFirstSave() {
        for (version in listOf("", "\"version\":1,")) {
            val data = UserBackup.decode("""{${version}"plans":[{"name":"Old","termCode":"202710"}],"degreePlans":[{"name":"Old"}]}""")
            assertEquals(2, data.version)
            assertNull(data.plans.single().preferences)
            assertEquals(emptyList<CourseEquivalence>(), data.degreePlans.single().courseEquivalences)
            roundTrip(data)
        }
    }

    @Test fun unknownFieldsAndPreferenceValuesLeaveKnownFieldsReadable() {
        val data = UserBackup.decode("""
            {"version":99,"future":{"nested":true},"preferences":{"future":1,"showWeekends":true},
             "plans":[{"name":"New","termCode":"202710","future":[],"preferences":{"seats":"future","campus":"Online"}}],
             "degreePlans":[{"name":"Degree","terms":[{"season":"FALL","year":2026,"future":true}]}]}
        """.trimIndent())
        assertEquals(99, data.version)
        assertEquals(AppPreferences(showWeekends = true), data.preferences)
        assertEquals(SchedulePreferences(campus = "Online"), data.plans.single().preferences)
        assertEquals(PlanSeason.FALL, data.degreePlans.single().terms.single().season)
        roundTrip(data)
    }

    @Test fun recoverySkipsDamagedEntriesWithoutReorderingSiblings() {
        val data = UserJson.decode("""
            {"preferences":false,"recents":{},"saved":[null,{},{"key":{"subject":"TEST","number":"1001"},"termCode":"202710","savedAt":7}],
             "plans":[{"name":"First","termCode":"202710"},false,{"name":"Missing term"},{"name":"Last","termCode":"202710"}],
             "watchlist":[{"crn":"123"}],"searchHistory":["x",4,null,{},false,"y"],
             "degreePlans":[null,{"name":"Good","courseEquivalences":"broken"}]}
        """.trimIndent())
        assertEquals(AppPreferences(backgroundRefreshEnabled = false), data.preferences)
        assertEquals(listOf(SavedCourse(key, term, 7)), data.saved)
        assertEquals(emptyList<RecentCourse>(), data.recents)
        assertEquals(listOf("First", "Last"), data.plans.map { it.name })
        assertEquals(emptyList<WatchItem>(), data.watchlist)
        assertEquals(listOf("x", "y"), data.searchHistory)
        assertEquals("Good", data.degreePlans.single().name)
        roundTrip(data)
    }

    @Test fun invalidCalendarHourDoesNotReenableBackgroundRefresh() {
        val data = UserJson.decode("""
            {"preferences":{"calendarStartHour":"bad","backgroundRefreshEnabled":false,"preferredCampus":"Online"}}
        """.trimIndent())
        assertEquals(AppPreferences(preferredCampus = "Online", backgroundRefreshEnabled = false), data.preferences)
    }

    @Test fun futureDegreeRowsDoNotDiscardThePlanOrKnownSiblings() {
        val data = UserJson.decode("""
            {"version":3,"degreePlans":[{
                "name":"Keep","id":"plan",
                "terms":[{"season":"FUTURE","year":2026},{"season":"SPRING","year":2027}],
                "completed":[{"label":"Keep"},false],
                "substitutions":[
                    {"ruleID":"new","ruleTitle":"New","change":{"type":"future"}},
                    {"ruleID":"old","ruleTitle":"Old","change":{"type":"app.termorganize.logic.degree.SubstitutionChange.Waive"}}
                ],
                "courseEquivalences":[{},{"course":{"subject":"TEST","number":"1001"},"countsAs":{"subject":"TEST","number":"1002"}}]
            }]}
        """.trimIndent())
        val plan = data.degreePlans.single()
        assertEquals("plan", plan.id)
        assertEquals(PlanSeason.SPRING, plan.terms.single().season)
        assertEquals("Keep", plan.completed.single().label)
        assertEquals(SubstitutionChange.Waive, plan.substitutions.single().change)
        assertEquals(key, plan.courseEquivalences.single().course)
        roundTrip(data)
    }

    @Test fun damagedCourseDoesNotDiscardItsTermOrRepeatedCoursesDuringRecovery() {
        val text = """
            {"degreePlans":[{"name":"Plan","terms":[
                {"id":"fall","season":"FALL","year":2026,"courses":[
                    {"id":"first","key":{"subject":"TEST","number":"1001"},"crn":"00123","credits":1.5},
                    {"id":"broken","credits":"bad"},
                    {"id":"last","key":{"subject":"TEST","number":"1001"},"crn":"00456","credits":3.0}
                ]},
                {"id":"spring","season":"SPRING","year":2027}
            ]}]}
        """.trimIndent()
        assertNull(UserBackup.decodeForImport(text))
        val recovered = requireNotNull(UserJson.recoverStored(text))
        assertFalse(recovered.complete)
        val data = recovered.data
        val terms = data.degreePlans.single().terms
        assertEquals(listOf("fall", "spring"), terms.map { it.id })
        assertEquals(listOf(
            DegreePlanCourse(id = "first", key = key, crn = "00123", credits = 1.5),
            DegreePlanCourse(id = "last", key = key, crn = "00456", credits = 3.0),
        ), terms.first().courses)
        roundTrip(data)
    }

    @Test fun nonArrayDegreeCollectionsKeepThePlanAndTermDuringRecovery() {
        val text = export("degreePlans" to """[{"name":"Plan","id":"p","terms":[{"season":"FALL","year":2026,"courses":{}}],"completed":false,"substitutions":"bad","courseEquivalences":7}]""")
        assertNull(UserBackup.decodeForImport(text))
        val recovered = requireNotNull(UserJson.recoverStored(text))
        assertFalse(recovered.complete)
        val plan = recovered.data.degreePlans.single()
        assertEquals("p", plan.id)
        assertEquals(PlanSeason.FALL, plan.terms.single().season)
        assertTrue(plan.terms.single().courses.isEmpty())
        assertTrue(plan.completed.isEmpty())
        assertTrue(plan.substitutions.isEmpty())
        assertTrue(plan.courseEquivalences.isEmpty())
        roundTrip(recovered.data)
    }

    @Test fun unreadableDocumentsNeverProduceReplacementData() {
        for (text in listOf("", " ", "null", "[]", "true", "42", "\"text\"", "{", """{"plans":[""", "{} trailing")) {
            assertNull(text, UserJson.recoverStored(text))
            assertNull(text, UserBackup.decodeForImport(text))
        }
    }

    @Test fun filesWithoutTheWholeExportStructureCannotReplaceData() {
        for (text in listOf(
            "{}", """{"version":2}""", """{"other":"data"}""",
            """{"application":"reader","searchHistory":["books"]}""",
            """{"version":2,"searchHistory":["books"]}""",
            """{"version":1,"plans":[{"name":"Good","termCode":"202710"}]}""",
            """{"preferences":{"showWeekends":true}}""",
        )) {
            assertNull(text, UserBackup.decodeForImport(text))
        }
        val whole = AppJson.user.parseToJsonElement(export("searchHistory" to """["books"]""")).jsonObject
        assertNotNull(UserBackup.decodeForImport(whole.toString()))
        for (section in whole.keys) {
            assertNull(section, UserBackup.decodeForImport(JsonObject(whole - section).toString()))
        }
    }

    @Test fun completeExportsWithDamagedRecordsCannotReplaceData() {
        for ((section, json) in listOf(
            "version" to "\"new\"", "preferences" to "false", "preferences" to "null", "plans" to "{}", "saved" to "[{}]",
            "plans" to """[{"name":"Good","termCode":"202710"},{}]""",
            "searchHistory" to """["good",false]""",
            "degreePlans" to """[{"name":"Plan","terms":[{"season":"FUTURE","year":2027}]}]""",
            "degreePlans" to """[{"name":"Plan","substitutions":[{"ruleID":"r","ruleTitle":"Rule","change":{"type":"future"}}]}]""",
        )) {
            assertNull("$section $json", UserBackup.decodeForImport(export(section to json)))
        }
    }

    @Test fun importRejectsScheduleConstraintsThatRecoveryWouldDrop() {
        val block = """"days":4,"start":540,"end":600"""
        for (json in listOf(
            "false", "[]", """{"blockedTimes":[false]}""", """{"blockedTimes":{}}""",
            """{"blockedTimes":[{$block},{"days":4,"start":"nine","end":600}]}""", """{"blockedTimes":[{"days":4,"start":540}]}""",
            """{"blockedTimes":[{$block,"strength":"future"}]}""", """{"blockedTimes":[{$block,"isEnabled":3}]}""",
            """{"blockedTimes":[{$block,"label":7}]}""", """{"timeOfDay":{"morning":"future"}}""", """{"timeOfDay":{"dawn":"avoid"}}""",
            """{"earliestStart":{}}""", """{"latestEnd":{"minutes":900,"strength":1}}""", """{"daysOff":"Friday"}""",
            """{"maxClassesPerDay":true}""", """{"dayLayout":"future"}""", """{"gaps":1}""", """{"breaks":"future"}""",
            """{"lunch":{"start":690}}""", """{"format":"future"}""", """{"seats":"future"}""", """{"campus":4}""",
            """{"campusStrength":"future"}""", """{"avoidedInstructors":["A",1]}""", """{"creditTarget":{"lower":12}}""",
            """{"daysOff":"4"}""", """{"maxClassesPerDay":"3"}""", """{"minimumBreakMinutes":"15"}""",
            """{"blockedTimes":[{$block,"isEnabled":"true"}]}""",
            """{"earliestStart":{"minutes":"540","strength":"required"}}""",
            """{"lunch":{"start":"690","end":840,"minutes":"30"}}""", """{"creditTarget":{"lower":"12","upper":"16"}}""",
        )) {
            val text = exportWithPreferences(json)
            assertNull(json, UserBackup.decodeForImport(text))
            // The same damage on the device still opens, but is known to be partial.
            val recovered = requireNotNull(UserJson.recoverStored(text))
            assertFalse(json, recovered.complete)
            assertEquals("Plan", recovered.data.plans.single().name)
        }
    }

    @Test fun importRejectsNullForNonNullableSchedulePreferences() {
        for (key in listOf(
            "timeOfDay", "daysOff", "daysOffStrength", "dayLayout", "gaps", "breaks",
            "minimumBreakMinutes", "minimumBreakStrength", "blockedTimes", "format", "formatStrength",
            "campusStrength", "seats", "preferredInstructors", "avoidedInstructors",
        )) {
            val text = exportWithPreferences("""{"$key":null}""")
            assertNull(key, UserBackup.decodeForImport(text))
            assertFalse(key, requireNotNull(UserJson.recoverStored(text)).complete)
        }
        for (key in listOf("earliestStart", "latestEnd", "maxClassesPerDay", "maxMinutesPerDay", "lunch", "campus", "creditTarget")) {
            val text = exportWithPreferences("""{"$key":null}""")
            assertNotNull(key, UserBackup.decodeForImport(text))
            assertTrue(key, requireNotNull(UserJson.recoverStored(text)).complete)
        }
    }

    @Test fun importKeepsEveryScheduleConstraintAndIgnoresAddedFields() {
        val preferences = SchedulePreferences(
            timeOfDay = mapOf(TimeBand.NIGHT to TimePreference.AVOID),
            earliestStart = TimeLimit(540), latestEnd = TimeLimit(1020, PreferenceStrength.PREFERRED),
            dayLayout = DayLayout.FEWER_DAYS, maxClassesPerDay = 3, maxMinutesPerDay = 300,
            gaps = GapPreference.COMPACT, breaks = BreakPreference.AT_LEAST, lunch = LunchBreak(),
            blockedTimes = listOf(BlockedTime("b", "Work", DaySet(4), 540, 600, PreferenceStrength.PREFERRED, false)),
            format = FormatPreference.IN_PERSON, campus = "Boston", seats = SeatPolicy.WAITLIST_OK,
            preferredInstructors = listOf("A"), avoidedInstructors = listOf("B"), creditTarget = CreditTarget(12, 16),
        )
        val encoded = SchedulePreferencesSerializer.encode(preferences)
        val added = JsonObject(encoded + ("newField" to JsonObject(emptyMap())))
        val data = requireNotNull(UserBackup.decodeForImport(exportWithPreferences(added.toString())))
        assertEquals(preferences, data.plans.single().preferences)
        // The first release wrote enum names.
        val legacy = exportWithPreferences("""{"seats":"OPEN_ONLY","timeOfDay":{"MORNING":"AVOID"},"campus":null}""")
        assertEquals(
            SchedulePreferences(timeOfDay = mapOf(TimeBand.MORNING to TimePreference.AVOID), seats = SeatPolicy.OPEN_ONLY),
            requireNotNull(UserBackup.decodeForImport(legacy)).plans.single().preferences,
        )
    }

    @Test fun importsUpgradeLegacyVersionsAndReadAdditiveFutureFields() {
        val old = UserBackup.decodeForImport(export("version" to "1", "searchHistory" to """["x"]"""))
        assertEquals(UserData(searchHistory = listOf("x")), old)
        val future = UserBackup.decodeForImport(
            export("version" to "42", "newSection" to "true", "preferences" to """{"showWeekends":true,"newField":7}"""),
        )
        assertEquals(UserData(version = 42, preferences = AppPreferences(showWeekends = true)), future)
    }

    @Test fun recoveryReportsWhetherAnythingWasLost() {
        for (text in listOf(
            UserBackup.encode(UserData()), """{"searchHistory":["x"]}""",
            """{"future":1,"plans":[{"name":"Old","termCode":"202710"}]}""",
        )) assertTrue(text, requireNotNull(UserJson.recoverStored(text)).complete)
        for (text in listOf("""{"plans":[false]}""", """{"plans":{}}""", """{"preferences":false}""")) {
            assertFalse(text, requireNotNull(UserJson.recoverStored(text)).complete)
        }
    }

    @Test fun unreadableRefreshChoiceStaysOff() {
        for (json in listOf("false", "[]", """{"backgroundRefreshEnabled":"bad","showWeekends":true}""")) {
            assertFalse(json, UserJson.decode("""{"preferences":$json}""").preferences.backgroundRefreshEnabled)
        }
        assertTrue(UserJson.decode("{}").preferences.backgroundRefreshEnabled)
    }
}

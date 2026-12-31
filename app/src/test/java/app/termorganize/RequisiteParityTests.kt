// Copyright (C) 2026 Term Organize contributors.
// SPDX-License-Identifier: AGPL-3.0-only

package app.termorganize

import app.termorganize.core.banner.BannerParsers
import app.termorganize.core.banner.HTMLText
import app.termorganize.core.model.AppJson
import app.termorganize.core.model.Course
import app.termorganize.core.model.CourseDependent
import app.termorganize.core.model.CourseEquivalences
import app.termorganize.core.model.CourseKey
import app.termorganize.core.model.CpsRestriction
import app.termorganize.core.model.PrerequisiteRole
import app.termorganize.core.model.Requisite
import app.termorganize.core.model.RestrictionKind
import app.termorganize.core.model.SectionRestriction
import app.termorganize.core.model.Subject
import app.termorganize.core.model.Term
import app.termorganize.core.model.TermCatalog
import app.termorganize.logic.degree.DegreePlanAnalysis
import app.termorganize.logic.degree.DegreePlanAnalysis.PrerequisiteStatus
import app.termorganize.logic.search.CatalogIndex
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.zip.GZIPInputStream

private fun key(code: String) = CourseKey.parse(code)!!
private fun course(code: String): Requisite = Requisite.course(key(code))
private fun all(vararg items: Requisite): Requisite = Requisite.and(items.toList())
private fun any(vararg items: Requisite): Requisite = Requisite.or(items.toList())

/** `((CS 2100 or CS 201M or CS 2510 or DS 2500) and (CS 1800 or MATH 209M or EECE 2160)) or CS 2700` */
private val algorithms = any(
    all(
        any(course("CS 2100"), course("CS 201M"), course("CS 2510"), course("DS 2500")),
        any(course("CS 1800"), course("MATH 209M"), course("EECE 2160")),
    ),
    course("CS 2700"),
)

/** Banner's prerequisite and corequisite tables, read into and/or trees. */
class RequisiteParserTests {
    private val subjects = BannerParsers.SubjectLookup(
        listOf(
            Subject("CS", "Computer Science"), Subject("DS", "Data Science"), Subject("MATH", "Mathematics"),
            Subject("EECE", "Electrical and Comp Engineerng"), Subject("POLS", "Politics & Human Rights"),
        ),
    )

    private fun row(
        andOr: String = "", open: Boolean = false, test: String = "", score: String = "",
        subject: String = "", number: String = "", level: String = "Undergraduate", grade: String = "D-", close: Boolean = false,
    ) = "<tr>\n" + listOf(andOr, if (open) "(" else "", test, score, subject, number, level, grade, if (close) ")" else "")
        .joinToString("\n") { "  <td>$it</td>" } + "\n</tr>"

    private fun parse(vararg rows: String) = BannerParsers.prerequisites(
        "<section aria-labelledby=\"preReqs\"><table class=\"basePreqTable\"><thead><tr><th>And/Or</th></tr></thead>" +
            "<tbody>${rows.joinToString("\n")}</tbody></table></section>",
        subjects,
    )

    @Test fun readsTheAlgorithmsTableBannerSends() {
        assertEquals(
            algorithms,
            parse(
                row(open = true, level = "", grade = ""),
                row(open = true, subject = "Computer Science", number = "2100"),
                row("Or", subject = "Computer Science - MMC", number = "201M"),
                row("Or", subject = "Computer Science", number = "2510"),
                row("Or", subject = "Data Science", number = "2500", close = true),
                row("And", open = true, subject = "Computer Science", number = "1800"),
                row("Or", subject = "Mathematics", number = "209M"),
                row("Or", subject = "Electrical and Comp Engineerng", number = "2160", close = true),
                row(level = "", grade = "", close = true),
                row("Or", subject = "Computer Science", number = "2700"),
            ),
        )
    }

    @Test fun eachGroupKeepsItsOwnConnective() {
        assertEquals(
            all(course("CS 1800"), any(course("CS 2100"), all(course("CS 2000"), course("CS 2001"))), course("MATH 1341")),
            parse(
                row(subject = "Computer Science", number = "1800"),
                row("And", open = true, subject = "Computer Science", number = "2100"),
                row("Or", open = true, subject = "Computer Science", number = "2000"),
                row("And", subject = "Computer Science", number = "2001", close = true),
                row(level = "", grade = "", close = true),
                row("And", subject = "Mathematics", number = "1341"),
            ),
        )
    }

    @Test fun redundantParenthesesCollapse() {
        assertEquals(course("CS 2100"), parse(row(open = true, subject = "Computer Science", number = "2100", close = true)))
        assertEquals(
            any(course("CS 2100"), course("CS 2510"), course("DS 2500")),
            parse(
                row(subject = "Computer Science", number = "2100"),
                row("Or", open = true, subject = "Computer Science", number = "2510"),
                row("Or", subject = "Data Science", number = "2500", close = true),
            ),
        )
        assertNull(parse(row(open = true), row(close = true)))
    }

    @Test fun unbalancedParenthesesKeepEveryCourse() {
        assertEquals(
            all(course("CS 1800"), course("CS 2100")),
            parse(row(subject = "Computer Science", number = "1800", close = true), row("And", subject = "Computer Science", number = "2100", close = true)),
        )
        assertEquals(
            any(course("CS 1800"), course("CS 2100")),
            parse(row(open = true, subject = "Computer Science", number = "1800"), row("Or", subject = "Computer Science", number = "2100")),
        )
    }

    /** Swift drops the Grade and Level columns too: plans hold no grades to compare them with. */
    @Test fun minimumGradesDoNotChangeTheTree() {
        for (grade in listOf("", "D-", "C", "C-", "B+")) {
            assertEquals(
                grade,
                all(course("CS 2100"), course("MATH 1341")),
                parse(
                    row(subject = "Computer Science", number = "2100", grade = grade),
                    row("And", subject = "Mathematics", number = "1341", level = "Graduate", grade = grade),
                ),
            )
        }
    }

    @Test fun placementTestsKeepOnlyNumericScores() {
        fun score(text: String) = (parse(row(test = "German Placement Test", score = text)) as Requisite.TestReq).score
        assertEquals(126.0, score("126"))
        assertEquals(3.5, score("3.5"))
        for (text in listOf("", "B", "80D", "80f", "NaN", "Infinity")) assertNull(text, score(text))
    }

    @Test fun overflowingPlacementScoresAreDropped() {
        val name = "German Placement Test"
        for (text in listOf("1e309", "-1e309")) {
            val parsed = parse(row(test = name, score = text))!!
            assertEquals(text, Requisite.test(name, null), parsed)
            assertEquals(name, parsed.summary)
            assertNull((parsed as Requisite.TestReq).scoreText)
            val json = AppJson.catalog.encodeToString(Requisite.serializer(), parsed)
            assertEquals(parsed, AppJson.catalog.decodeFromString(Requisite.serializer(), json))

            val cached = AppJson.catalog.decodeFromString(Requisite.serializer(), """{"test":"$name","score":$text}""")
            assertEquals("cached $text", parsed, cached)
            assertEquals(json, AppJson.catalog.encodeToString(Requisite.serializer(), cached))
        }
    }

    @Test fun subjectsResolveThroughSuffixesAndEntities() {
        assertEquals(
            any(course("POLS 1155"), course("CS 201M"), Requisite.course(CourseKey("Academic Writing - MMC", "101M"))),
            parse(
                row(subject = "Politics &amp; Human Rights", number = "1155"),
                row("Or", subject = "Computer Science - MMC", number = "201M"),
                row("Or", subject = "Academic Writing - MMC", number = "101M"),
            ),
        )
    }

    @Test fun corequisitesAreAllRequired() {
        fun table(rows: String) = BannerParsers.corequisites("<table><tbody>$rows</tbody></table>", subjects)
        val lab = "<tr><td>Computer Science</td><td>2101</td><td>Lab for CS 2100</td></tr>"
        assertEquals(course("CS 2101"), table(lab))
        assertEquals(
            all(course("CS 2101"), course("CS 1802")),
            table("$lab<tr><td></td><td>Computer Science</td><td>1802</td><td>Seminar</td></tr>"),
        )
        assertNull(table("<tr><td>Computer Science</td><td></td><td>No number</td></tr>"))
        assertNull(BannerParsers.corequisites("<section>No corequisite information available.</section>", subjects))
    }

    @Test fun characterReferencesDecodeLikeSwift() {
        assertEquals("\uD83D\uDE00 \uD83D\uDE00", HTMLText.decodeEntities("&#x1F600; &#128512;"))
        assertEquals("&#xD800; &#55296; &#x110000;", HTMLText.decodeEntities("&#xD800; &#55296; &#x110000;"))
        assertEquals("Espa\u00F1ol \u00FCber caf\u00E9", HTMLText.decodeEntities("Espa&ntilde;ol &uuml;ber caf&eacute;"))
    }
}

/** What a tree means for a set of courses, and how the course page reads it. */
class RequisiteEvaluationTests {
    @Test fun nestedGroupsNeedOneOfEachOrTheAlternative() {
        fun met(vararg codes: String) = algorithms.isSatisfied(codes.map(::key).toSet())
        assertTrue(met("CS 2510", "CS 1800"))
        assertTrue(met("CS 201M", "EECE 2160"))
        assertTrue(met("CS 2700"))
        assertFalse(met("CS 2510", "CS 2100"))
        assertFalse(met("CS 1800", "MATH 209M"))
        assertFalse(met())
    }

    @Test fun placementTestsCountOnlyWhenAssumed() {
        val placement = Requisite.test("German Placement Test", 226.0)
        assertFalse(placement.isSatisfied(emptySet()))
        assertTrue(placement.isSatisfied(emptySet(), assumeTestsMet = true))
        assertEquals(PrerequisiteStatus.Met, DegreePlanAnalysis.status(any(course("GRMN 1102"), placement), emptySet()))
        assertEquals(PrerequisiteStatus.Missing("GRMN 1102"), DegreePlanAnalysis.status(all(course("GRMN 1102"), placement), emptySet()))
    }

    @Test fun equivalentCoursesCoverNestedGroups() {
        val counting = CourseEquivalences.fromPairs(listOf(key("CS 2500") to key("CS 2000"), key("CS 2000") to key("CS 2100")))
        val taken = setOf(key("CS 2500"))
        assertEquals(PrerequisiteStatus.Missing("CS 1800 or MATH 209M or EECE 2160"), DegreePlanAnalysis.status((algorithms as Requisite.Or).items[0], taken, counting))
        assertEquals(PrerequisiteStatus.Met, DegreePlanAnalysis.status(algorithms, taken + key("CS 1800"), counting))
        assertEquals(1, DegreePlanAnalysis.missingCount(algorithms, emptySet()))
    }

    @Test fun repeatsAreShownOnce() {
        val a = course("CS 2100")
        val b = course("CS 2510")
        val c = course("CS 1800")
        assertEquals(all(any(a, b), c), all(any(a, a, b), all(c, c)).normalizedForDisplay())
        assertEquals("order does not matter", any(a, b), all(any(a, b), any(b, a)).normalizedForDisplay())
        assertEquals("a group that collapses joins its parent", any(a, b, c), any(all(any(a, b), any(b, a)), c).normalizedForDisplay())
        assertEquals(any(Requisite.test("T", 1.0), Requisite.test("T", 2.0)), any(Requisite.test("T", 1.0), Requisite.test("T", 2.0)).normalizedForDisplay())
        assertNull(all(any(), all()).normalizedForDisplay())
        assertEquals("simplified keeps repeats", any(a, a), any(a, a).simplified())
    }

    @Test fun scoresReadAsBannerWritesThem() {
        assertEquals("80", Requisite.TestReq("Biotechnology Lab Skills", 80.0).scoreText)
        assertEquals("3.5", Requisite.TestReq("Placement", 3.5).scoreText)
        assertNull("the name already says it", Requisite.TestReq("Placement in SPNS 1101", 1101.0).scoreText)
        assertNull(Requisite.TestReq("Graduate Admission", null).scoreText)
        assertEquals("Biotechnology Lab Skills (80)", Requisite.test("Biotechnology Lab Skills", 80.0).summary)
    }

    @Test fun treesRoundTripThroughJson() {
        val tree = all(algorithms, Requisite.test("German Placement Test", 126.0), Requisite.test("Graduate Admission", null))
        val text = AppJson.catalog.encodeToString(Requisite.serializer(), tree)
        assertEquals(tree, AppJson.catalog.decodeFromString(Requisite.serializer(), text))
        assertEquals(
            any(course("CS 2100"), Requisite.test("T", 80.0)),
            AppJson.catalog.decodeFromString(Requisite.serializer(), """{"or":[{"s":"CS","n":"2100"},{"test":"T","score":80}]}"""),
        )
    }
}

/** The "Prerequisite for" list: who names a course, and whether they need it. */
class ReversePrerequisiteTests {
    @Test fun roleTellsRequiredFromOneOption() {
        assertEquals(PrerequisiteRole.OPTION, algorithms.role(key("CS 2510")))
        assertEquals(PrerequisiteRole.OPTION, algorithms.role(key("CS 2700")))
        assertNull(algorithms.role(key("CS 4500")))
        assertEquals(PrerequisiteRole.REQUIRED, all(course("CS 1800"), any(course("CS 2100"), course("CS 2510"))).role(key("CS 1800")))
        assertEquals("named in every branch", PrerequisiteRole.REQUIRED, any(all(course("CS 1800"), course("CS 2100")), all(course("CS 1800"), course("DS 2500"))).role(key("CS 1800")))
        assertEquals("a repeat is not an alternative", PrerequisiteRole.REQUIRED, any(course("CS 1800"), course("CS 1800")).role(key("CS 1800")))
        assertEquals(PrerequisiteRole.OPTION, any(course("CS 1800"), Requisite.test("Graduate Admission", null)).role(key("CS 1800")))
    }

    @Test fun requiredDependentsComeFirst() {
        val trees = mapOf(key("CS 3000") to algorithms, key("CS 3500") to course("CS 2510"), key("CS 3650") to course("CS 2510"))
        val keys = listOf("CS 3000", "CS 3200", "CS 3500", "CS 3650").map(::key)
        assertEquals(
            listOf(
                CourseDependent(key("CS 3500"), PrerequisiteRole.REQUIRED),
                CourseDependent(key("CS 3650"), PrerequisiteRole.REQUIRED),
                CourseDependent(key("CS 3000"), PrerequisiteRole.OPTION),
                CourseDependent(key("CS 3200"), null),
            ),
            CourseDependent.arranged(keys, key("CS 2510"), trees::get),
        )
    }

    @Test fun linksFollowPrerequisitesOnlyAndDropStaleOnes() {
        val catalog = TermCatalog(
            term = Term("202710", "Fall 2026 Semester"),
            courses = listOf(
                Course("CS", "2510", "Fundamentals 2", postreqs = listOf(key("CS 9999"))),
                Course("CS", "2511", "Lab", coreqs = course("CS 2510")),
                Course("CS", "3500", "Object-Oriented Design", prereqs = any(course("CS 2510"), all(course("CS 2510"), course("CS 1800")))),
                Course("CS", "3000", "Algorithms", prereqs = algorithms),
            ),
        ).recomputePostreqs()
        val links = catalog.courses.associate { it.key to it.postreqs }
        assertEquals(listOf(key("CS 3000"), key("CS 3500")), links[key("CS 2510")])
        assertEquals(emptyList<CourseKey>(), links[key("CS 2511")])
    }

    @Test fun namesResolvedToCodesGainTheirReverseLinks() {
        val index = CatalogIndex.build(
            TermCatalog(
                term = Term("202710", "Fall 2026 Semester"),
                subjects = listOf(Subject("CS", "Computer Science")),
                courses = listOf(
                    Course("CS", "201M", "Data Structures"),
                    Course("CS", "3000", "Algorithms", prereqs = Requisite.course(CourseKey("Computer Science - MMC", "201M"))),
                ),
            ),
        )
        assertEquals(course("CS 201M"), index.course(key("CS 3000"))?.prereqs)
        assertEquals(listOf(key("CS 3000")), index.course(key("CS 201M"))?.postreqs)
    }

    @Test fun bundledCatalogLinksMatchTheirPrerequisites() {
        val files = File("src/main/assets/catalog").listFiles { file -> file.name.endsWith(".json.gz") }.orEmpty()
        assertTrue(files.isNotEmpty())
        for (file in files) {
            val text = GZIPInputStream(file.inputStream()).bufferedReader().use { it.readText() }
            val index = CatalogIndex.build(AppJson.catalog.decodeFromString(TermCatalog.serializer(), text))
            for (listed in index.courses) {
                for (dependent in listed.postreqs) {
                    val prereqs = index.course(dependent)?.prereqs
                    assertTrue("${listed.code} in $dependent", prereqs?.role(listed.key) != null)
                }
                val tree = listed.prereqs ?: continue
                val shown = tree.normalizedForDisplay()!!
                assertEquals(listed.code, tree.referencedCourses.toSet(), shown.referencedCourses.toSet())
                for (named in tree.referencedCourses) {
                    index.course(named)?.let { assertTrue("${listed.code} under ${named.description}", listed.key in it.postreqs) }
                    val alone = setOf(named)
                    assertEquals(tree.isSatisfied(alone, true), shown.isSatisfied(alone, true))
                }
            }
        }
    }
}

/** Enrollment restrictions read from Banner's fragment. */
class RestrictionParserTests {
    private fun must(category: String, vararg values: String) = SectionRestriction(RestrictionKind.MUST, category, values.toList())
    private fun cannot(category: String, vararg values: String) = SectionRestriction(RestrictionKind.CANNOT, category, values.toList())

    @Test fun readsTheFragmentBannerSends() {
        val html = """
            <section aria-labelledby="restrictions">
                <div class="infoicon"><span class="status-bold">Not all restrictions are applicable.</span></div> <br/>
                    <span class="status-bold">Must be enrolled in one of the following Levels:</span><br/>
                        <span class="detail-popup-indentation">CPS - Undergraduate Semester (UC)</span><br/>
                    <br/>
                    <span class="status-bold">Cannot be enrolled in one of the following Attributes:</span><br/>
                        <span class="detail-popup-indentation">International FullTime Student (ITFS)</span><br/>
                    <br/>
            </section>
        """.trimIndent()
        val parsed = BannerParsers.restrictions(html)
        assertEquals(
            listOf(must("Levels", "CPS - Undergraduate Semester (UC)"), cannot("Attributes", "International FullTime Student (ITFS)")),
            parsed,
        )
        assertEquals(true, CpsRestriction.isCpsOnly(parsed))
    }

    @Test fun blocksAndListItemsAreSeparateLines() {
        assertEquals(
            listOf(must("Levels", "Graduate", "Undergraduate"), cannot("Colleges", "School of Law")),
            BannerParsers.restrictions(
                "<p>Must be enrolled in one of the following Levels:</p><ul><li>Graduate</li><li>Undergraduate</li></ul>" +
                    "<div>Cannot be enrolled in one of the following Colleges:</div><div>School of Law</div>",
            ),
        )
        val mixed = BannerParsers.restrictions(
            "<div>Must be enrolled in one of the following Levels:</div><div>CPS - Undergraduate Semester (UC)</div><div>Graduate</div>",
        )
        assertEquals("a second level was once hidden in the first", false, CpsRestriction.isCpsOnly(mixed))
    }

    @Test fun headingsNeedValuesButNotAColon() {
        assertEquals(emptyList<SectionRestriction>(), BannerParsers.restrictions("Must be enrolled in one of the following Levels:<br/>"))
        assertEquals(
            listOf(must("Colleges", "College of Science")),
            BannerParsers.restrictions(
                "Must be enrolled in one of the following Majors:<br/>MUST be enrolled in one of the following Colleges<br/>College of Science<br/>",
            ),
        )
        assertEquals(emptyList<SectionRestriction>(), BannerParsers.restrictions("<section>No restriction information available.</section>"))
    }

    @Test fun everyNameForProfessionalStudiesCounts() {
        for (name in listOf("CPS", "CPS - Professional Studies", "cps-Graduate", "College of Professional Studies (PS)", "NU College of Professional Studies")) {
            assertEquals(name, true, CpsRestriction.isCpsOnly(listOf(must("Colleges", name))))
        }
        assertEquals(false, CpsRestriction.isCpsOnly(listOf(must("Colleges", "College of Professional Studies", "College of Science"))))
        assertEquals(false, CpsRestriction.isCpsOnly(listOf(cannot("Colleges", "College of Professional Studies"))))
    }
}

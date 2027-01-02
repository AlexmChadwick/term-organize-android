// Copyright (C) 2026 Term Organize contributors.
// SPDX-License-Identifier: AGPL-3.0-only

package app.termorganize

import app.termorganize.core.model.CourseKey
import app.termorganize.logic.degree.DegreePlan
import app.termorganize.logic.degree.DegreePlanAutofill
import app.termorganize.logic.degree.DegreePlanCourse
import app.termorganize.logic.degree.DegreePlanEditing
import app.termorganize.logic.degree.DegreePlanTerm
import app.termorganize.logic.degree.PlanSeason
import app.termorganize.logic.degree.DegreePlanFormat
import app.termorganize.logic.degree.DegreePlanPdf
import app.termorganize.logic.degree.UserData
import app.termorganize.logic.degree.UserJson
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DegreePlanPdfTests {
    @Test fun repeatedRowsKeepTheirOrderAndChosenHoursAcrossPages() {
        val row = DegreePlanCourse.of(CourseKey("CS", "8982"), "Readings (A)", 1.0, creditLow = 1.0, creditHigh = 8.0)
        val rows = List(45) { row.copy(id = "row-$it", credits = (it % 8 + 1).toDouble()) }
        val term = DegreePlanTerm(season = PlanSeason.FALL, year = 2026, courses = rows)
        val plan = DegreePlan(name = "Copies", completed = listOf(row), terms = listOf(term))

        val pdf = DegreePlanPdf.render(plan)
        assertEquals("2", Regex("""/Count (\d+)""").find(pdf.toString(Charsets.ISO_8859_1))?.groupValues?.get(1))
        val text = DegreePlanPdf.textFrom(pdf)!!
        val parsed = DegreePlanFormat.parse(text).plan
        assertEquals(row.title, parsed.completed.single().title)
        val restored = parsed.terms.single()
        assertEquals(rows.map { it.credits }, restored.courses.map { it.credits })
        assertEquals(rows.map { it.key }, restored.courses.map { it.key })
        assertEquals(rows.size, restored.courses.map { it.id }.toSet().size)
        assertEquals(term.credits, restored.credits, 0.0)
        assertTrue(text.contains(DegreePlanFormat.termHeader(term)))
    }

    @Test fun copiesAndDraftsLeaveStudentDetailsBehind() {
        val plan = DegreePlan(
            name = "Draft", program = "Computing", studentName = "NAME_TOKEN", studentID = "ID_TOKEN", importedFrom = "SOURCE_TOKEN.pdf",
        )
        val draft = DegreePlanAutofill.newDegreePlanDraft("New", plan, emptyList(), { null })
        for (copy in listOf(DegreePlanEditing.duplicate(plan, listOf(plan.name)), draft, DegreePlanEditing.removeStudentInfo(plan))) {
            assertEquals("Computing", copy.program)
            assertFalse(copy.hasPersonalDetails)
            assertFalse(UserJson.encode(UserData(degreePlans = listOf(copy))).contains("_TOKEN"))
        }
    }

    @Test fun studentDetailsRequireOptInForEveryExport() {
        val plan = DegreePlan(name = "Draft", studentName = "NAME_TOKEN", studentID = "ID_TOKEN")
        for (source in listOf(plan, plan.copy(studentName = null), plan.copy(studentID = null))) {
            val shared = DegreePlanPdf.render(source, includeStudent = true)
            val imported = DegreePlanFormat.parse(DegreePlanPdf.textFrom(shared)!!).plan
            assertEquals(source.studentName, imported.studentName)
            assertEquals(source.studentID, imported.studentID)

            val pdf = DegreePlanPdf.render(imported)
            for (output in listOf(pdf.toString(Charsets.ISO_8859_1), DegreePlanFormat.text(imported))) {
                assertFalse(output.contains("Student"))
                assertFalse(output.contains("NAME_TOKEN"))
                assertFalse(output.contains("ID_TOKEN"))
            }
        }
    }
}

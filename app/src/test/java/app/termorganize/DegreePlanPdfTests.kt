// Copyright (C) 2026 Term Organize contributors.
// SPDX-License-Identifier: AGPL-3.0-only

package app.termorganize

import app.termorganize.logic.degree.DegreePlan
import app.termorganize.logic.degree.DegreePlanFormat
import app.termorganize.logic.degree.DegreePlanPdf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class DegreePlanPdfTests {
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

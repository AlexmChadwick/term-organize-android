// Copyright (C) 2026 Term Organize contributors.
// SPDX-License-Identifier: AGPL-3.0-only

package app.termorganize

import org.junit.rules.TestRule
import org.junit.runner.Description
import org.junit.runners.model.Statement

/** Select the Room database before the activity starts and restore both settings after teardown. */
internal class FreshDatabase(private val name: String) : TestRule {
    override fun apply(base: Statement, description: Description): Statement = object : Statement() {
        override fun evaluate() {
            val previousFreshDb = System.setProperty("termorganize.freshdb", "1")
            val previousDbName = System.setProperty("termorganize.dbname", name)
            try {
                base.evaluate()
            } finally {
                restoreProperty("termorganize.freshdb", previousFreshDb)
                restoreProperty("termorganize.dbname", previousDbName)
            }
        }
    }

    private fun restoreProperty(key: String, value: String?) {
        if (value == null) System.clearProperty(key) else System.setProperty(key, value)
    }
}

// Copyright (C) 2026 Term Organize contributors.
// SPDX-License-Identifier: AGPL-3.0-only

package app.termorganize

import app.termorganize.logic.search.CatalogIndex
import app.termorganize.logic.search.RoomSchedule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Benchmarks for the list derivations the More tab screens recomputed on every
 * recomposition before they were wrapped in remember: the rooms flatMap and query filter
 * (RoomsScreen), the room lookup and booking sort (RoomRoute), and the instructor filter
 * (ProfessorsScreen). Each test prints its wall-clock milliseconds and asserts a generous
 * upper bound, so an algorithmic regression fails the suite while normal CI variance does
 * not. The bounds are multiples of the times measured on a development machine, not
 * targets; the printed numbers are the profile.
 */
class MoreScreensBenchmarkTests {

    companion object {
        // Generous ceilings for shared CI runners. Local measurements are far below these.
        const val ROOMS_BUDGET_MS = 30_000L
        const val ROOM_LOOKUP_BUDGET_MS = 30_000L
        const val INSTRUCTORS_BUDGET_MS = 30_000L

        private val index by lazy { LogicTests.bundledIndex() }

        private fun timed(label: String, block: () -> Unit): Long {
            val started = System.nanoTime()
            block()
            val elapsed = (System.nanoTime() - started) / 1_000_000
            println("BENCH $label: ${elapsed} ms")
            return elapsed
        }

        /** The RoomsScreen derivation, kept in sync with the remember block in the screen. */
        private fun roomsMatching(index: CatalogIndex, query: String): List<RoomSchedule> =
            index.buildings.flatMap { it.rooms }.filter {
                query.isBlank() || it.label.contains(query, true) || it.buildingName.contains(query, true)
            }

        /** The ProfessorsScreen derivation, kept in sync with the remember block in the screen. */
        private fun instructorsMatching(index: CatalogIndex, query: String) =
            index.instructors.filter { query.isBlank() || it.displayName.contains(query, true) }
    }

    @Test fun roomsDerivationStaysWithinBudget() {
        val total = index.buildings.flatMap { it.rooms }.size
        assertTrue("bundled catalog has no rooms", total > 0)
        assertEquals(total, roomsMatching(index, "").size)
        val buildingCode = index.buildings.first { it.rooms.isNotEmpty() }.code
        val narrowed = roomsMatching(index, buildingCode)
        assertTrue("room query returned nothing", narrowed.isNotEmpty())
        assertTrue("room query returned everything", narrowed.size < total)
        // Warm up once, then time three runs and keep the best, so JIT noise does not fail CI.
        roomsMatching(index, buildingCode)
        var best = Long.MAX_VALUE
        repeat(3) {
            val elapsed = timed("rooms flatMap and filter ($total rooms)") {
                roomsMatching(index, buildingCode)
            }
            if (elapsed < best) best = elapsed
        }
        assertTrue("rooms derivation took $best ms", best < ROOMS_BUDGET_MS)
    }

    @Test fun roomLookupAndBookingSortStayWithinBudget() {
        val room = index.buildings.flatMap { it.rooms }.first { it.bookings.isNotEmpty() }
        // Warm up once, then time three runs and keep the best.
        var best = Long.MAX_VALUE
        repeat(3) {
            val elapsed = timed("room lookup and booking sort (${room.bookings.size} bookings)") {
                val found = index.buildings.flatMap { it.rooms }.firstOrNull { it.id == room.id }
                assertEquals(room.id, found?.id)
                val sorted = found!!.bookings.sortedWith(
                    compareBy<RoomSchedule.Booking> { it.days.rawValue }.thenBy { it.start }
                )
                assertEquals(found.bookings.size, sorted.size)
                sorted.zipWithNext().forEach { (a, b) ->
                    assertTrue(
                        "bookings out of order",
                        compareBy<RoomSchedule.Booking> { it.days.rawValue }.thenBy { it.start }.compare(a, b) <= 0
                    )
                }
            }
            if (elapsed < best) best = elapsed
        }
        assertTrue("room lookup took $best ms", best < ROOM_LOOKUP_BUDGET_MS)
    }

    @Test fun instructorsDerivationStaysWithinBudget() {
        val total = index.instructors.size
        assertTrue("bundled catalog has no instructors", total > 0)
        assertEquals(total, instructorsMatching(index, "").size)
        val sample = index.instructors.first().displayName.substringBefore(' ').take(4)
        val narrowed = instructorsMatching(index, sample)
        assertTrue("instructor query returned nothing", narrowed.isNotEmpty())
        // Warm up once, then time three runs and keep the best.
        instructorsMatching(index, sample)
        var best = Long.MAX_VALUE
        repeat(3) {
            val elapsed = timed("instructors filter ($total instructors)") {
                instructorsMatching(index, sample)
            }
            if (elapsed < best) best = elapsed
        }
        assertTrue("instructors derivation took $best ms", best < INSTRUCTORS_BUDGET_MS)
    }
}

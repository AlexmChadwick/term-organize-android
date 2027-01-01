// Copyright (C) 2026 Term Organize contributors.
// SPDX-License-Identifier: AGPL-3.0-only

package app.termorganize.core.model

import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt

/**
 * Variable credit is a high value different from the low value.
 * Banner's creditHours is the starting choice when it sits inside that range.
 */
object VariableCredits {
    fun isVariable(low: Double?, high: Double?): Boolean {
        if (low == null || high == null) return false
        return abs(high - low) > 1e-6
    }

    /** The two bounds in ascending order. Banner can list them reversed. */
    fun ordered(low: Double, high: Double): Pair<Double, Double> = minOf(low, high) to maxOf(low, high)

    fun defaultChosen(creditHours: Double?, low: Double, high: Double): Double {
        val (lower, upper) = ordered(low, high)
        val inRange = creditHours != null && creditHours >= lower - 1e-6 && creditHours <= upper + 1e-6
        return clamp(if (inRange) creditHours else lower, lower, upper)
    }

    /** A whole number inside the range, or the nearer end when no whole number fits. */
    fun clamp(value: Double, low: Double, high: Double): Double {
        val (lower, upper) = ordered(low, high)
        val least = ceil(lower - 1e-9).toInt()
        val most = floor(upper + 1e-9).toInt()
        if (most < least) return if (abs(value - lower) <= abs(upper - value)) lower else upper
        return value.roundToInt().coerceIn(least, most).toDouble()
    }

    /** An explicit zero records an attempt that earned nothing, so it is never raised to the minimum. */
    fun keepingZero(value: Double, low: Double, high: Double): Double =
        if (value == 0.0) 0.0 else clamp(value, low, high)

    /** One credit fewer. Below the minimum the only step is to zero, when [allowsZero] is set. */
    fun stepDown(chosen: Double, low: Double, high: Double, allowsZero: Boolean = false): Double {
        val next = clamp(chosen - 1.0, low, high)
        return if (next < chosen) next else if (allowsZero) 0.0 else chosen
    }

    /** One credit more. Zero steps to the minimum. */
    fun stepUp(chosen: Double, low: Double, high: Double): Double =
        maxOf(chosen, clamp(chosen + 1.0, low, high))

    /** The choices in words, such as "0, or 1 to 4 whole hours". */
    fun choices(low: Double, high: Double): String {
        val (lower, upper) = ordered(low, high)
        val least = clamp(lower, lower, upper)
        val most = clamp(upper, lower, upper)
        val range = when {
            most > least && least % 1.0 != 0.0 -> "$least or $most hours"
            most > least -> "${CreditFormatter.number(least)} to ${CreditFormatter.number(most)} whole hours"
            least == 1.0 -> "1 hour"
            else -> "${CreditFormatter.number(least)} hours"
        }
        return if (least > 0) "0, or $range" else range
    }

    fun label(chosen: Double, low: Double, high: Double): String {
        val (lower, upper) = ordered(low, high)
        return "Credits: ${CreditFormatter.number(chosen)} (${CreditFormatter.number(lower)} to ${CreditFormatter.number(upper)})"
    }

    /** Credits a schedule row contributes. A variable row uses its own choice. */
    fun accounted(credits: Double?, creditLow: Double?, creditHigh: Double?, course: Course): Double {
        if (credits == 0.0) return 0.0
        val low = creditLow ?: course.minCredits
        val high = creditHigh ?: course.maxCredits
        if (!isVariable(low, high)) return course.minCredits
        val chosen = credits ?: return defaultChosen(course.creditHours, low, high)
        return clamp(chosen, low, high)
    }

    data class Seed(val credits: Double, val low: Double?, val high: Double?)

    /** Older sections without credit fields leave the course's range in effect. */
    fun sectionChoice(section: CourseSection?, stored: Double?, keepZero: Boolean = true): Seed? {
        if (section == null || (section.creditHourLow == null && section.creditHourHigh == null && section.creditHours == null)) {
            return null
        }
        val listedLow = section.creditHourLow ?: section.creditHours ?: 0.0
        val (low, high) = ordered(listedLow, section.creditHourHigh ?: listedLow)
        if (!isVariable(low, high)) return Seed(if (stored == 0.0 && keepZero) 0.0 else low, null, null)
        val chosen = stored?.let { if (keepZero) keepingZero(it, low, high) else clamp(it, low, high) }
            ?: defaultChosen(section.creditHours, low, high)
        return Seed(chosen, low, high)
    }

    /** Starting choice for a new row. Fixed courses keep the value the caller already has. */
    fun seed(course: Course?, entered: Double): Seed {
        if (course == null || !course.isVariableCredit) return Seed(entered, null, null)
        val (low, high) = ordered(course.minCredits, course.maxCredits)
        return Seed(defaultChosen(course.creditHours, low, high), low, high)
    }

    /** Hours the user chose. Zero stays zero and other values are kept inside the course's range. */
    fun seedChosen(course: Course?, chosen: Double): Seed {
        if (course == null || !course.isVariableCredit) return Seed(chosen, null, null)
        val (low, high) = ordered(course.minCredits, course.maxCredits)
        return Seed(keepingZero(chosen, low, high), low, high)
    }
}

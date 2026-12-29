// Copyright (C) 2026 Term Organize contributors.
// SPDX-License-Identifier: AGPL-3.0-only

package app.termorganize.logic.degree

import app.termorganize.core.model.AppJson
import app.termorganize.core.model.CourseKey
import app.termorganize.core.model.CreditFormatter
import app.termorganize.core.model.Term
import app.termorganize.logic.schedule.ScheduleFilters
import app.termorganize.logic.schedule.SchedulePreferences
import app.termorganize.logic.schedule.SchedulePreferencesSerializer
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import java.time.Instant
import java.util.UUID

const val COURSE_COLOR_COUNT = 10

@Serializable
data class PlanCourse(
    val key: CourseKey,
    val isRequired: Boolean = true,
    val excludedCRNs: Set<String> = emptySet(),
    val colorIndex: Int = 0,
    /** Manually chosen section. Identity is this CRN in the plan's term, not the course number. */
    val crn: String? = null,
    /** Chosen credits for a variable-credit course. Null until a value is saved. */
    val credits: Double? = null,
    val creditLow: Double? = null,
    val creditHigh: Double? = null,
) {
    val id: CourseKey get() = key
    val manualCRN: String? get() = crn?.trim()?.takeIf { it.isNotEmpty() }
    val isVariableCredit: Boolean get() = app.termorganize.core.model.VariableCredits.isVariable(creditLow, creditHigh)
}

@Serializable
data class SchedulePlan(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val termCode: String,
    val courses: List<PlanCourse> = emptyList(),
    val selectedCRNs: List<String> = emptyList(),
    val filters: ScheduleFilters = ScheduleFilters(),
    val preferences: SchedulePreferences? = null,
    val favoriteCombinations: List<List<String>> = emptyList(),
    val isPrimary: Boolean = false,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
) {
    fun contains(key: CourseKey) = courses.any { it.key == key }

    /**
     * A second entry with the same subject and number is allowed only when every entry for that
     * number already has a manual CRN and [crn] is a different one. The same CRN cannot be added twice.
     */
    fun admitsCourse(key: CourseKey, crn: String?): Boolean {
        val manual = crn?.trim()?.takeIf { it.isNotEmpty() }
        if (manual != null && courses.any { it.manualCRN == manual }) return false
        val same = courses.filter { it.key == key }
        if (same.isEmpty()) return true
        if (manual == null) return false
        if (same.any { it.manualCRN == null }) return false
        return true
    }
    val nextColorIndex: Int
        get() {
            val used = courses.map { it.colorIndex }.toSet()
            return (0 until COURSE_COLOR_COUNT).firstOrNull { it !in used } ?: courses.size % COURSE_COLOR_COUNT
        }
}

@Serializable
data class WatchItem(
    val termCode: String,
    val crn: String,
    val courseKey: CourseKey,
    val courseTitle: String,
    val sectionLabel: String,
    val addedAt: Long = System.currentTimeMillis(),
    val lastSeatsRemaining: Int,
    val lastWaitlistRemaining: Int,
    val seatCapacity: Int,
    val lastCheckedAt: Long? = null,
    val notifyOnWaitlist: Boolean = false,
    val lastNotifiedAt: Long? = null,
) {
    val id: String get() = "$termCode|$crn"
}

@Serializable
data class SavedCourse(val key: CourseKey, val termCode: String, val savedAt: Long = System.currentTimeMillis())

@Serializable
data class RecentCourse(val key: CourseKey, val termCode: String, val openedAt: Long = System.currentTimeMillis())

@Serializable
data class AppPreferences(
    val selectedTermCode: String? = null,
    val preferredCampus: String? = null,
    val hasCompletedOnboarding: Boolean = false,
    val showWeekends: Boolean = false,
    val autoRefreshSeats: Boolean = true,
    val backgroundRefreshEnabled: Boolean = true,
    val calendarStartHour: Int = 8,
    val calendarEndHour: Int = 21,
    val dynamicColor: Boolean = true,
    val darkTheme: String = "system",
)

enum class PlanSeason {
    WINTER, SPRING, SUMMER_A, SUMMER_FULL, SUMMER_B, FALL,
    ;

    val exportName: String
        get() = when (this) {
            WINTER -> "Winter"
            SPRING -> "Spring"
            SUMMER_A -> "Summer Session A"
            SUMMER_FULL -> "Summer Full"
            SUMMER_B -> "Summer Session B"
            FALL -> "Fall"
        }
    val shortName: String
        get() = when (this) {
            SUMMER_A -> "Summer A"
            SUMMER_B -> "Summer B"
            SUMMER_FULL -> "Summer"
            else -> exportName
        }
    val startMonth: Int
        get() = when (this) {
            WINTER, SPRING -> 1
            SUMMER_A, SUMMER_FULL -> 5
            SUMMER_B -> 7
            FALL -> 9
        }
    val orderWithinMonth: Int
        get() = when (this) {
            WINTER -> 0
            SPRING -> 1
            SUMMER_A -> 0
            SUMMER_FULL -> 1
            else -> 0
        }

    fun matches(season: Term.Season): Boolean = when (this to season) {
        FALL to Term.Season.FALL, SPRING to Term.Season.SPRING, WINTER to Term.Season.WINTER -> true
        SUMMER_A to Term.Season.SUMMER1, SUMMER_A to Term.Season.SUMMER_FULL -> true
        SUMMER_B to Term.Season.SUMMER2, SUMMER_B to Term.Season.SUMMER_FULL -> true
        SUMMER_FULL to Term.Season.SUMMER_FULL, SUMMER_FULL to Term.Season.SUMMER1, SUMMER_FULL to Term.Season.SUMMER2 -> true
        else -> false
    }

    companion object {
        fun fromExportName(raw: String): PlanSeason? {
            val s = raw.lowercase().split(Regex("\\s+")).filter { it.isNotEmpty() }.joinToString(" ")
            return when (s) {
                "fall", "autumn" -> FALL
                "spring" -> SPRING
                "winter" -> WINTER
                "summer session a", "summer a", "summer 1", "summer i", "summer session 1" -> SUMMER_A
                "summer session b", "summer b", "summer 2", "summer ii", "summer session 2" -> SUMMER_B
                "summer full", "summer", "full summer", "summer session full" -> SUMMER_FULL
                else -> null
            }
        }

        fun fromTerm(season: Term.Season): PlanSeason = when (season) {
            Term.Season.FALL -> FALL
            Term.Season.WINTER -> WINTER
            Term.Season.SPRING -> SPRING
            Term.Season.SUMMER1 -> SUMMER_A
            Term.Season.SUMMER_FULL -> SUMMER_FULL
            Term.Season.SUMMER2 -> SUMMER_B
        }
    }
}

@Serializable
data class DegreePlanCourse(
    val id: String = UUID.randomUUID().toString(),
    val key: CourseKey? = null,
    val label: String = "",
    val title: String = "",
    val credits: Double = 0.0,
    /** Optional manually chosen section. A repeated course number does not need one. */
    val crn: String? = null,
    /** Set together when this row is variable credit. Absent on a fixed-credit row. */
    val creditLow: Double? = null,
    val creditHigh: Double? = null,
) {
    val manualCRN: String? get() = crn?.trim()?.takeIf { it.isNotEmpty() }
    val isVariableCredit: Boolean get() = app.termorganize.core.model.VariableCredits.isVariable(creditLow, creditHigh)
    val isCoop: Boolean get() = isCoop(key, title)

    /**
     * A row with no credit, such as a withdrawal, that stays in the plan as history only.
     * Co-ops and courses the catalog offers for zero credit are finished work, not attempts.
     */
    fun isUncreditedAttempt(offeredForZero: (CourseKey) -> Boolean = { false }): Boolean =
        credits <= 0 && !isCoop && (creditLow == null || creditLow > 0) && !(key != null && offeredForZero(key))

    companion object {
        private val coopTitle = Regex("""(?i)co-?op\s+(?:work\s+)?experience|cooperative\s+education""")

        fun isCoop(key: CourseKey?, title: String): Boolean =
            key?.subject == "COOP" || coopTitle.containsMatchIn(title)

        fun of(
            key: CourseKey?,
            title: String,
            credits: Double,
            label: String? = null,
            id: String = UUID.randomUUID().toString(),
            crn: String? = null,
            creditLow: Double? = null,
            creditHigh: Double? = null,
        ) = DegreePlanCourse(id, key, label ?: key?.description ?: "", title, credits, crn, creditLow, creditHigh)
    }
}

@Serializable
data class DegreePlanTerm(
    val id: String = UUID.randomUUID().toString(),
    val season: PlanSeason,
    val year: Int,
    val courses: List<DegreePlanCourse> = emptyList(),
) {
    val name: String get() = "${season.exportName} $year"
    val shortName: String get() = "${season.shortName} $year"
    val credits: Double get() = courses.sumOf { it.credits }
    val monthIndex: Int get() = year * 12 + season.startMonth - 1
    val sortKey: Int get() = monthIndex * 4 + season.orderWithinMonth
    fun matches(term: Term) = term.calendarYear == year && season.matches(term.season)

    val degreePlanBannerCode: String
        get() = when (season) {
            PlanSeason.FALL -> "${year + 1}10"
            PlanSeason.WINTER -> "${year}20"
            PlanSeason.SPRING -> "${year}30"
            PlanSeason.SUMMER_A -> "${year}40"
            PlanSeason.SUMMER_FULL -> "${year}50"
            PlanSeason.SUMMER_B -> "${year}60"
        }

    fun degreePlanHasEnded(now: Instant = Instant.now()): Boolean {
        val window = TermCalendar.window(degreePlanBannerCode) ?: return false
        return window.endInclusive.isBefore(now)
    }
}

object DegreePlanText {
    fun credits(value: Double) = "${CreditFormatter.number(value)} ${if (value == 1.0) "credit" else "credits"}"
    fun courses(count: Int) = if (count == 1) "1 course" else "$count courses"
}

@Serializable
data class CourseEquivalence(
    val id: String = UUID.randomUUID().toString(),
    val course: CourseKey,
    val countsAs: CourseKey,
    val note: String = "",
)

@Serializable
data class RequirementReplacement(
    val count: Int? = null,
    val hours: Double? = null,
    val likeRuleID: String? = null,
    val likeRuleTitle: String? = null,
    val courses: List<CourseKey> = emptyList(),
    val courseNumbers: CourseNumberLimit? = null,
) {
    val summary: String
        get() {
            val amount = when {
                count != null -> if (count == 1) "1 course" else "$count courses"
                hours != null -> "${trimNumber(hours)} semester hours"
                else -> "Courses"
            }
            val sources = mutableListOf<String>()
            likeRuleTitle?.let { sources += "like $it" }
            if (courses.isNotEmpty()) sources += "from ${courses.joinToString(", ") { it.description }}"
            var text = (listOf(amount) + sources).joinToString(" ")
            if (likeRuleTitle != null) courseNumbers?.summary?.let { text += ", $it" }
            return text
        }
}

@Serializable
sealed class CourseNumberLimit {
    @Serializable
    data object SameAsRequirement : CourseNumberLimit()
    @Serializable
    data object AnyNumber : CourseNumberLimit()
    @Serializable
    data class AtLeast(val minimum: Int) : CourseNumberLimit()

    val summary: String?
        get() = when (this) {
            SameAsRequirement -> null
            AnyNumber -> "any course number"
            is AtLeast -> "numbered $minimum or higher"
        }
}

@Serializable
sealed class SubstitutionChange {
    @Serializable
    data class CountCourse(val key: CourseKey, val rowId: String? = null) : SubstitutionChange()
    @Serializable
    data class Replace(val replacement: RequirementReplacement) : SubstitutionChange()
    @Serializable
    data object Waive : SubstitutionChange()
}

@Serializable
data class RequirementSubstitution(
    val id: String = UUID.randomUUID().toString(),
    val ruleID: String,
    val ruleTitle: String,
    val change: SubstitutionChange,
    val note: String = "",
    val approvedOn: Long? = null,
    val createdAt: Long = System.currentTimeMillis(),
)

@Serializable
data class DegreePlan(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val program: String? = null,
    val studentName: String? = null,
    val studentID: String? = null,
    val completed: List<DegreePlanCourse> = emptyList(),
    val terms: List<DegreePlanTerm> = emptyList(),
    val isPrimary: Boolean = false,
    val importedFrom: String? = null,
    val printedAt: Long? = null,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
    val catalogYear: Int? = null,
    val catalogProgramPath: String? = null,
    val catalogProgramTitle: String? = null,
    val concentrationID: String? = null,
    val substitutions: List<RequirementSubstitution> = emptyList(),
    val courseEquivalences: List<CourseEquivalence> = emptyList(),
) {
    val completedCredits: Double get() = completed.sumOf { it.credits }
    val plannedCredits: Double get() = terms.sumOf { it.credits }

    /**
     * A course already in the plan can be added again, with or without a CRN.
     * Each row keeps its own id. Repeats are warned and still count; saving is never blocked.
     * Schedule plans keep the separate pinned-CRN rule in [SchedulePlan.admitsCourse].
     */
    fun admits(@Suppress("UNUSED_PARAMETER") course: DegreePlanCourse): Boolean = true
    /** Every completed course number, including attempts that earned nothing. */
    val completedKeys: Set<CourseKey> get() = completed.mapNotNull { it.key }.toSet()

    /** Completed course numbers that can satisfy a prerequisite. */
    fun satisfyingCompletedKeys(offeredForZero: (CourseKey) -> Boolean = { false }): Set<CourseKey> =
        satisfyingKeys(completed, offeredForZero)

    fun sorted(): DegreePlan = copy(terms = terms.sortedBy { it.sortKey })
    fun termMatching(term: Term): DegreePlanTerm? = terms.firstOrNull { it.matches(term) }
    val declaredEquivalences: app.termorganize.core.model.CourseEquivalences
        get() = app.termorganize.core.model.CourseEquivalences.fromPairs(courseEquivalences.map { it.course to it.countsAs })

    fun setCourseNumbers(limit: CourseNumberLimit?, substitutionId: String): DegreePlan {
        val next = substitutions.map { substitution ->
            if (substitution.id != substitutionId) substitution
            else {
                val replacement = (substitution.change as? SubstitutionChange.Replace)?.replacement ?: return@map substitution
                substitution.copy(change = SubstitutionChange.Replace(replacement.copy(courseNumbers = limit)))
            }
        }
        return copy(substitutions = next)
    }

    fun declareEquivalence(course: CourseKey, countsAs: CourseKey, note: String = "Renumbered"): DegreePlan {
        if (course == countsAs || declaredEquivalences.areEquivalent(course, countsAs)) return this
        return copy(courseEquivalences = courseEquivalences + CourseEquivalence(course = course, countsAs = countsAs, note = note))
    }

    fun removeEquivalence(id: String): DegreePlan =
        copy(courseEquivalences = courseEquivalences.filter { it.id != id })

    fun degreePlanUpcomingTerms(now: Instant = Instant.now()): List<DegreePlanTerm> =
        terms.filter { !it.degreePlanHasEnded(now) }

    fun degreePlanNextTerm(now: Instant = Instant.now()): DegreePlanTerm? =
        degreePlanUpcomingTerms(now).firstOrNull { it.courses.isNotEmpty() }

    val degreePlanCompletedLine: String
        get() = if (completed.isEmpty()) "No completed courses yet" else "${DegreePlanText.credits(completedCredits)} completed"

    fun degreePlanNextSummary(now: Instant = Instant.now()): String? {
        val next = degreePlanNextTerm(now) ?: return null
        return "${next.name} · ${DegreePlanText.credits(next.credits)} · ${DegreePlanText.courses(next.courses.size)}"
    }

    fun degreePlanNextLine(now: Instant = Instant.now()): String {
        degreePlanNextSummary(now)?.let { return "Next: $it" }
        if (terms.isEmpty()) return "No semesters planned yet"
        if (degreePlanUpcomingTerms(now).isEmpty()) return "No upcoming semesters"
        return "No courses planned yet"
    }

    companion object {
        fun satisfyingKeys(
            courses: List<DegreePlanCourse>,
            offeredForZero: (CourseKey) -> Boolean = { false },
        ): Set<CourseKey> = courses.filter { !it.isUncreditedAttempt(offeredForZero) }.mapNotNull { it.key }.toSet()
    }
}

@Serializable
data class UserData(
    /** 2 stores a chosen credit value on each variable-credit row. Older documents omit it and still load. */
    val version: Int = 2,
    val preferences: AppPreferences = AppPreferences(),
    val saved: List<SavedCourse> = emptyList(),
    val recents: List<RecentCourse> = emptyList(),
    val plans: List<SchedulePlan> = emptyList(),
    val watchlist: List<WatchItem> = emptyList(),
    val searchHistory: List<String> = emptyList(),
    val degreePlans: List<DegreePlan> = emptyList(),
)

/** [complete] is false when part of the document was unreadable, so saving [data] over it would lose that part. */
data class RecoveredUser(val data: UserData, val complete: Boolean)

object UserJson {
    fun encode(data: UserData): String = AppJson.user.encodeToString(UserData.serializer(), data)
    fun decode(text: String): UserData = decodeElement(AppJson.user.parseToJsonElement(text))

    fun recoverStored(text: String): RecoveredUser? = try {
        (AppJson.user.parseToJsonElement(text) as? JsonObject)?.let { root ->
            decodeStrict(root)?.let { RecoveredUser(it, complete = true) }
                ?: RecoveredUser(decodeElement(root), complete = false)
        }
    } catch (_: IllegalArgumentException) {
        null
    }

    /** Null when any known field or row is unreadable. Unknown fields are still ignored. */
    fun decodeStrict(root: JsonObject): UserData? {
        val data = try {
            AppJson.user.decodeFromJsonElement(UserData.serializer(), root)
        } catch (_: IllegalArgumentException) {
            return null
        }
        // The schedule preferences serializer replaces damaged values with defaults instead of failing.
        val readable = root.array("plans").orEmpty().all { plan ->
            val preferences = (plan as? JsonObject)?.get("preferences")
            preferences == null || preferences is JsonNull || SchedulePreferencesSerializer.isReadable(preferences)
        }
        return if (readable) data.copy(version = maxOf(data.version, UserData().version)) else null
    }

    fun decodeElement(element: JsonElement): UserData {
        val obj = element.jsonObject
        return UserData(
            version = maxOf(obj.int("version") ?: 1, 2),
            preferences = decodePreferences(obj["preferences"]),
            saved = obj.decodeEach("saved", SavedCourse.serializer()),
            recents = obj.decodeEach("recents", RecentCourse.serializer()),
            plans = obj.decodeEach("plans", SchedulePlan.serializer()),
            watchlist = obj.decodeEach("watchlist", WatchItem.serializer()),
            searchHistory = obj.array("searchHistory")?.mapNotNull { element ->
                val primitive = element as? JsonPrimitive ?: return@mapNotNull null
                if (primitive.isString) primitive.content else null
            } ?: emptyList(),
            degreePlans = obj.decodeEach("degreePlans") { DegreePlan.decodeLenient(it) },
        )
    }

    private fun decodePreferences(element: JsonElement?): AppPreferences {
        if (element == null) return AppPreferences()
        // An unreadable choice about background requests must not turn them on.
        val obj = element as? JsonObject ?: return AppPreferences(backgroundRefreshEnabled = false)
        val serializer = AppPreferences.serializer()
        return try {
            AppJson.user.decodeFromJsonElement(serializer, obj)
        } catch (_: IllegalArgumentException) {
            // A bad setting must not reset unrelated choices such as background refresh.
            val readable = obj.filter { (key, value) ->
                val field = JsonObject(mapOf(key to value))
                runCatching { AppJson.user.decodeFromJsonElement(serializer, field) }.isSuccess
            }
            val decoded = AppJson.user.decodeFromJsonElement(serializer, JsonObject(readable))
            val refresh = "backgroundRefreshEnabled"
            if (refresh in obj && refresh !in readable) decoded.copy(backgroundRefreshEnabled = false) else decoded
        }
    }

    private fun JsonObject.int(key: String) = (this[key] as? JsonPrimitive)?.content?.toIntOrNull()
    private fun JsonObject.array(key: String) = this[key] as? JsonArray
}

private fun <T> JsonObject.decodeEach(key: String, serializer: KSerializer<T>): List<T> =
    decodeEach(key) { AppJson.user.decodeFromJsonElement(serializer, it) }

private inline fun <T> JsonObject.decodeEach(key: String, decode: (JsonElement) -> T): List<T> {
    val array = this[key] as? JsonArray ?: return emptyList()
    return array.mapNotNull {
        try {
            decode(it)
        } catch (_: IllegalArgumentException) {
            null
        }
    }
}

private fun JsonObject.withoutArrays(vararg keys: String) =
    JsonObject(filterNot { (key, value) -> key in keys && value is JsonArray })

fun DegreePlan.Companion.decodeLenient(element: JsonElement): DegreePlan {
    try {
        return AppJson.user.decodeFromJsonElement(serializer(), element)
    } catch (_: IllegalArgumentException) {
        // New seasons and substitution types can be unreadable on an older installation.
        // Retry arrays row by row, keeping validation of the plan itself.
        val obj = element.jsonObject
        val fields = JsonObject(obj - "courseEquivalences").withoutArrays("terms", "substitutions", "completed")
        return AppJson.user.decodeFromJsonElement(serializer(), fields).copy(
            terms = obj.decodeEach("terms") { row ->
                val term = row.jsonObject
                AppJson.user.decodeFromJsonElement(DegreePlanTerm.serializer(), term.withoutArrays("courses")).copy(
                    courses = term.decodeEach("courses", DegreePlanCourse.serializer()),
                )
            },
            completed = obj.decodeEach("completed", DegreePlanCourse.serializer()),
            substitutions = obj.decodeEach("substitutions", RequirementSubstitution.serializer()),
            courseEquivalences = obj.decodeEach("courseEquivalences", CourseEquivalence.serializer()),
        )
    }
}

data class ScheduleFromDegree(val plan: SchedulePlan, val isNew: Boolean, val courseCount: Int)

/** What the primary degree plan does with a course, for the tag on a course page. */
data class CourseDegreePlanStanding(val planId: String, val kind: Kind) {
    sealed class Kind {
        data class Completed(val via: CourseKey?) : Kind()
        data class Planned(val semester: String, val via: CourseKey?) : Kind()
    }

    val text: String
        get() = when (val kind = kind) {
            is Kind.Completed -> kind.via?.let { "Completed via ${it.description}" } ?: "Completed"
            is Kind.Planned -> kind.via?.let { "Planned via ${it.description} · ${kind.semester}" } ?: "Planned · ${kind.semester}"
        }
    val symbol: String
        get() = when (kind) {
            is Kind.Completed -> "checkmark.circle.fill"
            is Kind.Planned -> "calendar"
        }
    val spokenText: String
        get() = when (val kind = kind) {
            is Kind.Completed -> kind.via?.let { "Completed via ${it.description}, in your degree plan" } ?: "Completed, in your degree plan"
            is Kind.Planned -> kind.via?.let { "Planned via ${it.description} for ${kind.semester} in your degree plan" }
                ?: "Planned for ${kind.semester} in your degree plan"
        }
}

class UserDataStore(var data: UserData = UserData()) {
    val plans: List<SchedulePlan> get() = data.plans
    val degreePlans: List<DegreePlan> get() = data.degreePlans
    val primaryDegreePlan: DegreePlan? get() = degreePlans.firstOrNull { it.isPrimary } ?: degreePlans.maxByOrNull { it.updatedAt }

    fun degreePlan(id: String) = degreePlans.firstOrNull { it.id == id }

    fun plansIn(termCode: String) = plans.filter { it.termCode == termCode }

    fun courseIsInSchedule(termCode: String, key: CourseKey, crn: String? = null): Boolean =
        plansIn(termCode).any { plan -> plan.contains(key) && (crn == null || crn in plan.selectedCRNs) }

    fun plan(id: String) = plans.firstOrNull { it.id == id }

    fun addCourse(
        key: CourseKey,
        planId: String,
        required: Boolean = true,
        crn: String? = null,
        credits: Double? = null,
        creditLow: Double? = null,
        creditHigh: Double? = null,
    ): Boolean {
        var added = false
        updatePlan(planId) { plan ->
            if (!plan.admitsCourse(key, crn)) plan
            else {
                added = true
                val manual = crn?.trim()?.takeIf { it.isNotEmpty() }
                plan.copy(
                    courses = plan.courses + PlanCourse(
                        key,
                        isRequired = required,
                        colorIndex = plan.nextColorIndex,
                        crn = manual,
                        credits = credits,
                        creditLow = creditLow,
                        creditHigh = creditHigh,
                    ),
                    selectedCRNs = if (manual == null || manual in plan.selectedCRNs) plan.selectedCRNs else plan.selectedCRNs + manual,
                )
            }
        }
        return added
    }

    fun removeCourse(
        key: CourseKey,
        planId: String,
        sectionsOfCourse: List<String> = emptyList(),
        crn: String? = null,
        rowIndex: Int? = null,
    ) {
        val drop = sectionsOfCourse.toSet()
        updatePlan(planId) { plan ->
            app.termorganize.logic.schedule.PlanEditing.removeCourse(
                plan = plan,
                key = key,
                crn = crn,
                rowIndex = rowIndex,
                sectionsOfCourse = drop,
            )
        }
    }

    fun courseDegreePlanStanding(
        key: CourseKey,
        offeredForZero: (CourseKey) -> Boolean = { false },
    ): CourseDegreePlanStanding? {
        val plan = primaryDegreePlan ?: return null
        val equivalences = plan.declaredEquivalences
        val taken = plan.satisfyingCompletedKeys(offeredForZero)
        fun plans(term: DegreePlanTerm, wanted: CourseKey) =
            term.courses.any { it.key == wanted && !it.isUncreditedAttempt(offeredForZero) }
        val counted = equivalences.satisfier(key, taken)
        if (counted != null) {
            return CourseDegreePlanStanding(plan.id, CourseDegreePlanStanding.Kind.Completed(if (counted == key) null else counted))
        }
        val direct = plan.terms.firstOrNull { plans(it, key) }
        if (direct != null) return CourseDegreePlanStanding(plan.id, CourseDegreePlanStanding.Kind.Planned(direct.shortName, null))
        for (other in equivalences.equivalents(key).sorted()) {
            val term = plan.terms.firstOrNull { plans(it, other) } ?: continue
            return CourseDegreePlanStanding(plan.id, CourseDegreePlanStanding.Kind.Planned(term.shortName, other))
        }
        return null
    }

    fun scheduleForDegreePlan(semester: DegreePlanTerm, termCode: String): ScheduleFromDegree? {
        val rows = semester.courses.mapNotNull { course ->
            course.key?.let { key ->
                SyncedRow(key, course.manualCRN, course.credits, course.creditLow, course.creditHigh)
            }
        }
        if (rows.isEmpty()) return null
        val identity = rows.map { it.key to it.crn }
        val existing = plansIn(termCode).firstOrNull { plan ->
            plan.courses.map { it.key to it.manualCRN } == identity
        }
        if (existing != null) {
            updatePlan(existing.id) { ScheduleCourseSync.merge(it, rows) }
            return ScheduleFromDegree(plan(existing.id)!!, false, rows.size)
        }
        val created = createPlan(DegreePlanEditing.scheduleName(semester, plansIn(termCode).map { it.name }), termCode)
        updatePlan(created.id) { ScheduleCourseSync.merge(it, rows) }
        val stored = plans.first { it.id == created.id }
        return ScheduleFromDegree(stored, true, rows.size)
    }

    fun duplicatePlan(id: String): SchedulePlan? {
        val plan = plan(id) ?: return null
        val copy = plan.copy(
            id = UUID.randomUUID().toString(),
            name = "${plan.name} Copy",
            isPrimary = false,
            createdAt = System.currentTimeMillis(),
            updatedAt = System.currentTimeMillis(),
        )
        data = data.copy(plans = data.plans + copy)
        return copy
    }

    fun createPlan(name: String, termCode: String): SchedulePlan {
        val plan = SchedulePlan(name = name, termCode = termCode, isPrimary = data.plans.none { it.termCode == termCode })
        data = data.copy(plans = data.plans + plan)
        return plan
    }

    fun updatePlan(id: String, block: (SchedulePlan) -> SchedulePlan) {
        data = data.copy(plans = data.plans.map { if (it.id == id) block(it).copy(updatedAt = System.currentTimeMillis()) else it })
    }

    fun deletePlan(id: String) {
        val plan = data.plans.firstOrNull { it.id == id } ?: return
        var next = data.plans.filter { it.id != id }
        if (plan.isPrimary) {
            val i = next.indexOfFirst { it.termCode == plan.termCode }
            if (i >= 0) next = next.toMutableList().also { it[i] = it[i].copy(isPrimary = true) }
        }
        data = data.copy(plans = next)
    }

    fun setPrimaryPlan(id: String) {
        val term = data.plans.firstOrNull { it.id == id }?.termCode ?: return
        data = data.copy(plans = data.plans.map { if (it.termCode == term) it.copy(isPrimary = it.id == id) else it })
    }

    fun addDegreePlan(plan: DegreePlan): DegreePlan {
        var stored = plan
        if (data.degreePlans.isEmpty()) stored = stored.copy(isPrimary = true)
        if (stored.isPrimary) {
            data = data.copy(degreePlans = data.degreePlans.map { it.copy(isPrimary = false) })
        }
        data = data.copy(degreePlans = data.degreePlans + stored)
        return stored
    }

    fun setPrimaryDegreePlan(id: String) {
        data = data.copy(degreePlans = data.degreePlans.map { it.copy(isPrimary = it.id == id) })
    }

    fun deleteDegreePlan(id: String) {
        val wasPrimary = degreePlan(id)?.isPrimary == true
        var next = data.degreePlans.filter { it.id != id }
        if (wasPrimary && next.isNotEmpty() && next.none { it.isPrimary }) {
            next = next.toMutableList().also { it[0] = it[0].copy(isPrimary = true) }
        }
        data = data.copy(degreePlans = next)
    }

    fun activePrimaryPlan(now: Instant = Instant.now()): SchedulePlan? {
        val candidates = data.plans.mapNotNull { plan ->
            if (!plan.isPrimary || plan.selectedCRNs.isEmpty()) return@mapNotNull null
            val window = TermCalendar.window(plan.termCode) ?: return@mapNotNull null
            plan to window
        }
        candidates.filter { now in it.second }.maxByOrNull { it.first.selectedCRNs.size }?.let { return it.first }
        candidates.filter { it.second.start.isAfter(now) }.minByOrNull { it.second.start }?.let { return it.first }
        val cutoff = now.minusSeconds(14L * 24 * 3600)
        return candidates.filter { !it.second.endInclusive.isBefore(cutoff) }.maxByOrNull { it.second.endInclusive }?.first
    }
}

data class TimeWindow(val start: Instant, val endInclusive: Instant) {
    operator fun contains(instant: Instant) = !instant.isBefore(start) && !instant.isAfter(endInclusive)
}

object TermCalendar {
    val newYork: java.time.ZoneId = java.time.ZoneId.of("America/New_York")

    fun window(termCode: String): TimeWindow? {
        val term = Term(termCode, "")
        val year = term.calendarYear
        val (start, end) = when (term.season) {
            Term.Season.FALL -> (9 to 1) to (12 to 23)
            Term.Season.WINTER -> (1 to 1) to (3 to 31)
            Term.Season.SPRING -> (1 to 3) to (4 to 30)
            Term.Season.SUMMER1 -> (5 to 1) to (6 to 30)
            Term.Season.SUMMER_FULL -> (5 to 1) to (8 to 20)
            Term.Season.SUMMER2 -> (6 to 25) to (8 to 20)
        }
        val first = java.time.LocalDate.of(year, start.first, start.second).atStartOfDay(newYork).toInstant()
        val lastDay = java.time.LocalDate.of(year, end.first, end.second)
        val last = lastDay.plusDays(1).atStartOfDay(newYork).toInstant().minusMillis(1000)
        return TimeWindow(first, last)
    }
}

private fun trimNumber(value: Double): String =
    if (kotlin.math.abs(value % 1.0) < 1e-9) value.toInt().toString() else value.toString()

fun JsonObject.putIf(key: String, value: String?) = buildJsonObject {
    for ((k, v) in this@putIf) put(k, v)
    if (value != null) put(key, value)
}

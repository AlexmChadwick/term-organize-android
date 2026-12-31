// Copyright (C) 2026 Term Organize contributors.
// SPDX-License-Identifier: AGPL-3.0-only
// Derived in part from SearchNEU packages/scraper requisite types (AGPL-3.0). See NOTICE.md.

package app.termorganize.core.model

import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.descriptors.buildClassSerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonDecoder
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonEncoder
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.PrimitiveSerialDescriptor
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.math.BigDecimal
import java.math.RoundingMode
import java.util.Locale

@Serializable(with = RequisiteSerializer::class)
sealed class Requisite {
    data class CourseReq(val key: CourseKey) : Requisite()
    data class TestReq(val name: String, val score: Double?) : Requisite() {
        /** The minimum score, unless it only repeats the name ("Placement in SPNS 1101", 1101). */
        val scoreText: String? get() = score?.let(::formatScore)?.takeIf { it !in name }
    }
    data class And(val items: List<Requisite>) : Requisite()
    data class Or(val items: List<Requisite>) : Requisite()

    val referencedCourses: List<CourseKey>
        get() {
            val seen = LinkedHashSet<CourseKey>()
            fun visit(r: Requisite) {
                when (r) {
                    is CourseReq -> seen.add(r.key)
                    is TestReq -> Unit
                    is And -> r.items.forEach(::visit)
                    is Or -> r.items.forEach(::visit)
                }
            }
            visit(this)
            return seen.toList()
        }

    fun isSatisfied(completed: Set<CourseKey>, assumeTestsMet: Boolean = false): Boolean = when (this) {
        is CourseReq -> key in completed
        is TestReq -> assumeTestsMet
        is And -> items.all { it.isSatisfied(completed, assumeTestsMet) }
        is Or -> items.any { it.isSatisfied(completed, assumeTestsMet) }
    }

    fun mapCourses(transform: (CourseKey) -> CourseKey): Requisite = when (this) {
        is CourseReq -> CourseReq(transform(key))
        is TestReq -> this
        is And -> And(items.map { it.mapCourses(transform) })
        is Or -> Or(items.map { it.mapCourses(transform) })
    }

    fun simplified(): Requisite? = when (this) {
        is CourseReq, is TestReq -> this
        is And -> merge(items.mapNotNull { it.simplified() }, asAnd = true)
        is Or -> merge(items.mapNotNull { it.simplified() }, asAnd = false)
    }

    /**
     * [simplified], with an alternative Banner lists more than once kept once, whatever the order of
     * its members. `(A or A or B) and (C and D)` reads as `(A or B) and C and D`. Null when nothing is left.
     */
    fun normalizedForDisplay(): Requisite? = when (this) {
        is CourseReq, is TestReq -> this
        is And -> merge(items.mapNotNull { it.normalizedForDisplay() }, asAnd = true, unique = true)
        is Or -> merge(items.mapNotNull { it.normalizedForDisplay() }, asAnd = false, unique = true)
    }

    /**
     * How [course] figures in this requisite: required when nothing else meets it, an option when
     * something else does, null when it is not named. Placement tests count as met, as in the degree
     * plan's own checks, so `A or [Graduate Admission]` does not require A.
     */
    fun role(course: CourseKey): PrerequisiteRole? {
        val tree = normalizedForDisplay() ?: return null
        val named = tree.referencedCourses.toSet()
        if (course !in named) return null
        return if (tree.isSatisfied(named - course, assumeTestsMet = true)) PrerequisiteRole.OPTION else PrerequisiteRole.REQUIRED
    }

    val summary: String
        get() = when (this) {
            is CourseReq -> key.description
            is TestReq -> if (score != null) "$name (${formatScore(score)})" else name
            is And -> items.joinToString(" and ") { if (it.isCondition) "(${it.summary})" else it.summary }
            is Or -> items.joinToString(" or ") { if (it.isCondition) "(${it.summary})" else it.summary }
        }

    /** Names a requisite whatever the order of its members, to spot repeats. */
    private val displayKey: String
        get() = when (this) {
            is CourseReq -> "c:${key.description}"
            is TestReq -> "t:$name:${score ?: ""}"
            is And -> items.map { it.displayKey }.sorted().joinToString(",", "and(", ")")
            is Or -> items.map { it.displayKey }.sorted().joinToString(",", "or(", ")")
        }

    val isCondition: Boolean get() = this is And || this is Or

    companion object {
        fun course(key: CourseKey) = CourseReq(key)
        fun test(name: String, score: Double?) = TestReq(name, score)
        fun and(items: List<Requisite>) = And(items)
        fun or(items: List<Requisite>) = Or(items)

        private fun merge(items: List<Requisite>, asAnd: Boolean, unique: Boolean = false): Requisite? {
            val flat = items.flatMap { child ->
                when {
                    asAnd && child is And -> child.items
                    !asAnd && child is Or -> child.items
                    else -> listOf(child)
                }
            }
            val members = if (unique) flat.distinctBy { it.displayKey } else flat
            return when (members.size) {
                0 -> null
                1 -> members[0]
                else -> if (asAnd) And(members) else Or(members)
            }
        }

        private fun formatScore(score: Double): String =
            BigDecimal.valueOf(score).setScale(2, RoundingMode.HALF_EVEN).stripTrailingZeros().toPlainString()
    }
}

/** What a course is to the prerequisites that name it. */
enum class PrerequisiteRole(val caption: String) {
    REQUIRED("Required"),
    OPTION("One option"),
}

/** A course whose prerequisites name another one. The role is null when they cannot be read. */
data class CourseDependent(val key: CourseKey, val role: PrerequisiteRole?) {
    companion object {
        /** Courses that require [course] first, then those where it is one option, then the rest. */
        fun arranged(keys: List<CourseKey>, course: CourseKey, prerequisites: (CourseKey) -> Requisite?): List<CourseDependent> =
            keys.map { CourseDependent(it, prerequisites(it)?.role(course)) }
                .sortedBy { it.role?.ordinal ?: PrerequisiteRole.entries.size }
    }
}

object RequisiteSerializer : KSerializer<Requisite> {
    override val descriptor: SerialDescriptor = buildClassSerialDescriptor("Requisite")

    override fun serialize(encoder: Encoder, value: Requisite) {
        val json = encoder as JsonEncoder
        json.encodeJsonElement(toElement(value))
    }

    override fun deserialize(decoder: Decoder): Requisite {
        val json = decoder as JsonDecoder
        return fromElement(json.decodeJsonElement())
    }

    private fun toElement(value: Requisite): JsonElement = when (value) {
        is Requisite.CourseReq -> buildJsonObject {
            put("s", value.key.subject)
            put("n", value.key.number)
        }
        is Requisite.TestReq -> buildJsonObject {
            put("test", value.name)
            if (value.score != null) put("score", value.score)
        }
        is Requisite.And -> buildJsonObject { put("and", JsonArray(value.items.map(::toElement))) }
        is Requisite.Or -> buildJsonObject { put("or", JsonArray(value.items.map(::toElement))) }
    }

    private fun fromElement(element: JsonElement): Requisite {
        val obj = element.jsonObject
        if ("and" in obj) return Requisite.And(obj.getValue("and").jsonArray.map(::fromElement))
        if ("or" in obj) return Requisite.Or(obj.getValue("or").jsonArray.map(::fromElement))
        if ("test" in obj) {
            val score = (obj["score"] as? JsonPrimitive)?.doubleOrNull?.takeIf { it.isFinite() }
            return Requisite.TestReq(obj.getValue("test").jsonPrimitive.content, score)
        }
        val subject = obj["s"]?.jsonPrimitive?.content ?: obj["subject"]?.jsonPrimitive?.content ?: ""
        val number = obj["n"]?.jsonPrimitive?.content ?: obj["number"]?.jsonPrimitive?.content ?: ""
        return Requisite.CourseReq(CourseKey(subject, number))
    }
}

object DaySetSerializer : KSerializer<DaySet> {
    override val descriptor: SerialDescriptor = PrimitiveSerialDescriptor("DaySet", PrimitiveKind.INT)
    override fun serialize(encoder: Encoder, value: DaySet) {
        encoder.encodeInt(value.rawValue and 0x7F)
    }
    override fun deserialize(decoder: Decoder): DaySet = DaySet(decoder.decodeInt() and 0x7F)
}

object AppJson {
    val catalog = kotlinx.serialization.json.Json {
        ignoreUnknownKeys = true
        explicitNulls = false
        encodeDefaults = true
        isLenient = true
    }
    val user = kotlinx.serialization.json.Json {
        ignoreUnknownKeys = true
        explicitNulls = false
        encodeDefaults = true
        prettyPrint = true
    }
}

fun String?.nilIfBlank(): String? = this?.trim()?.takeIf { it.isNotEmpty() }

fun foldText(s: String): String = s.lowercase(Locale.US)

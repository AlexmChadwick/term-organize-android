// Copyright (C) 2026 Term Organize contributors.
// SPDX-License-Identifier: AGPL-3.0-only

package app.termorganize.logic.search

import java.text.CollationKey
import java.text.Collator

/** Orders names the way a file list does: by the device language, with "Studio 2" before "Studio 10". */
object StandardOrder {
    private class Part(val number: String?, val text: CollationKey?)

    private class Key(private val parts: List<Part>, private val raw: String) : Comparable<Key> {
        override fun compareTo(other: Key): Int {
            for (i in 0 until minOf(parts.size, other.parts.size)) {
                val a = parts[i]
                val b = other.parts[i]
                val order = when {
                    a.number != null && b.number != null ->
                        compareValuesBy(a.number, b.number, { it.length }, { it })
                    a.number != null -> -1
                    b.number != null -> 1
                    else -> a.text!!.compareTo(b.text!!)
                }
                if (order != 0) return order
            }
            return if (parts.size != other.parts.size) parts.size.compareTo(other.parts.size) else raw.compareTo(other.raw)
        }
    }

    private val chunk = Regex("\\p{Nd}+|[^\\p{Nd}\\s]+")

    fun <T> sorted(items: List<T>, text: (T) -> String): List<T> {
        // Case only breaks ties, or "studio 10" would come before "Studio 2".
        val collator = Collator.getInstance().apply { strength = Collator.SECONDARY }
        return items.map { key(text(it), collator) to it }.sortedBy { it.first }.map { it.second }
    }

    private fun key(value: String, collator: Collator): Key = Key(
        chunk.findAll(value).map { match ->
            if (Character.isDigit(match.value.codePointAt(0))) Part(digits(match.value), null)
            else Part(null, collator.getCollationKey(match.value))
        }.toList(),
        value,
    )

    private fun digits(value: String): String = buildString {
        value.codePoints().forEach { append(Character.digit(it, 10)) }
    }.trimStart('0')
}

package com.paleblueapps.springadmin.core

import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.YearMonth
import java.time.ZoneId
import java.time.temporal.ChronoUnit

/**
 * A search box query split into `field=value` filters (e.g. `id=22 postalCode=94110`)
 * and the remaining free text. Text filters match values containing the text; `field~text`
 * matches values with all its letters in any order instead (`city~li` also finds Milan).
 * Numbers and dates also compare: `price>=100`, `createdAt<2026-02`; a partial date covers
 * its whole year, month or day. `phone=null` finds rows without one, and `status!=shipped`
 * everything else, rows without a status included. Only names in [fields] count as filters (matched
 * case-insensitively); anything else, like `foo=bar`, stays part of the free text, whose
 * words can each match a different field: `wireless AUD-002`.
 * Values with spaces can be quoted: `city="San Francisco"`. Quoting the whole term,
 * `"city=san"`, searches for that literal text instead of filtering.
 *
 * [parseGroups] splits a query on upper-case `OR` into groups that each must match
 * fully; `AND` is optional since terms in a group already all have to match.
 */
data class AdminSearchQuery(
    val filters: List<Filter>,
    val text: String,
    // The free text's words, each matched on its own; a quoted phrase is one word
    val words: List<String> = listOfNotNull(text.ifBlank { null }),
) {
    data class Filter(
        val field: String,
        val value: String,
        // =, !=, ~ (letters in any order), >, >=, < or <=
        val op: String = "=",
        val quoted: Boolean = false,
    ) {
        val fuzzy get() = op == "~"

        // phone=null / phone!=null; a quoted "null" is the text
        val isNull get() = !quoted && value.equals("null", ignoreCase = true) && op in setOf("=", "!=")
    }

    companion object {
        // A whole term that is a filter: field=value, field>=value or field="value with spaces"
        private val filterToken = Regex("""(\w+)(!=|>=|<=|=|~|>|<)("[^"]*"|[^\s"]*)""")

        /** The most terms a search uses; [tooManyTerms] says when some were dropped. */
        const val MAX_TERMS = 32

        // Each term is a condition and a `~` filter one per distinct letter. SQLite refuses a query
        // over 1000 conditions deep, so terms past this many are dropped, the same for every search.
        private const val MAX_CONDITIONS = 256

        fun tooManyTerms(q: String?) = q != null && keptTerms(q).size < term.findAll(q).count()

        private fun keptTerms(q: String): List<String> {
            var conditions = 0
            return term
                .findAll(q)
                .map { it.value }
                .take(MAX_TERMS)
                .takeWhile { t ->
                    val fuzzy = filterToken.matchEntire(t)?.takeIf { it.groupValues[2] == "~" }
                    conditions += fuzzy?.let {
                        it.groupValues[3]
                            .removeSurrounding("\"")
                            .lowercase()
                            .toSet()
                            .size
                    } ?: 1
                    conditions <= MAX_CONDITIONS
                }.toList()
        }

        /** Operators that compare, for numbers and dates. */
        val comparisons = setOf(">", ">=", "<", "<=")

        /**
         * The `[start, end)` a date filter value covers, as [type]: `2026` the whole year, `2026-02`
         * the month, `2026-02-03` the day, `2026-02-03T10:00` the minute. A full timestamp
         * (`2026-02-03T10:00:00.5`, `2026-02-03T10:00:00Z`) is that millisecond. Null if it isn't one,
         * or names a time of day [zone]'s clocks skip.
         */
        fun dateRange(
            raw: String,
            type: Class<*>,
            zone: ZoneId = ZoneId.systemDefault(),
        ): Pair<Comparable<*>, Comparable<*>>? =
            // Dates at the edge of what java.time holds (+999999999-12-31) overflow when the end is added
            runCatching { dateRangeOrThrow(raw, type, zone) }.getOrNull()

        private fun dateRangeOrThrow(
            raw: String,
            type: Class<*>,
            zone: ZoneId,
        ): Pair<Comparable<*>, Comparable<*>>? {
            val text = raw.replace(' ', 'T')
            // With an offset it is one instant; a millisecond wide, the precision values are stored at
            runCatching { OffsetDateTime.parse(text) }.getOrNull()?.let { t ->
                val end = t.plus(1, ChronoUnit.MILLIS)
                return when (type) {
                    LocalDateTime::class.java -> {
                        t.atZoneSameInstant(zone).toLocalDateTime() to
                            end.atZoneSameInstant(zone).toLocalDateTime()
                    }

                    OffsetDateTime::class.java -> {
                        t to end
                    }

                    Instant::class.java -> {
                        t.toInstant() to end.toInstant()
                    }

                    else -> {
                        null
                    }
                }
            }
            val (start, end) =
                runCatching {
                    when (text.length) {
                        4 -> {
                            LocalDate.of(text.toInt(), 1, 1).atStartOfDay().let { it to it.plusYears(1) }
                        }

                        7 -> {
                            YearMonth
                                .parse(text)
                                .atDay(1)
                                .atStartOfDay()
                                .let { it to it.plusMonths(1) }
                        }

                        10 -> {
                            LocalDate.parse(text).atStartOfDay().let { it to it.plusDays(1) }
                        }

                        16 -> {
                            LocalDateTime.parse(text).let { it to it.plusMinutes(1) }
                        }

                        19 -> {
                            LocalDateTime.parse(text).let { it to it.plusSeconds(1) }
                        }

                        else -> {
                            LocalDateTime.parse(text).let { it to it.plus(1, ChronoUnit.MILLIS) }
                        }
                    }
                }.getOrNull() ?: return null
            return when (type) {
                LocalDateTime::class.java -> {
                    start to end
                }

                LocalDate::class.java -> {
                    if (raw.length <= 10) start.toLocalDate() to end.toLocalDate() else null
                }

                OffsetDateTime::class.java, Instant::class.java -> {
                    val (zonedStart, zonedEnd) =
                        if (text.length <= 10) {
                            // Use the first valid time even when the gap containing midnight began the previous day.
                            start.toLocalDate().atStartOfDay(zone) to end.toLocalDate().atStartOfDay(zone)
                        } else {
                            // A skipped local time never happened. atZone would silently move it forward.
                            if (zone.rules.getValidOffsets(start).isEmpty()) return null
                            start.atZone(zone) to end.atZone(zone)
                        }
                    if (type == Instant::class.java) {
                        zonedStart.toInstant() to zonedEnd.toInstant()
                    } else {
                        zonedStart.toOffsetDateTime() to zonedEnd.toOffsetDateTime()
                    }
                }

                else -> {
                    null
                }
            }
        }

        /** Whether a filter's type can be one of [dateRange]'s. */
        fun isDate(type: Class<*>) =
            type == LocalDate::class.java || type == LocalDateTime::class.java ||
                type == OffsetDateTime::class.java || type == Instant::class.java

        /**
         * Whether [value] passes [op] against the `[start, end)` a filter value covers; a single
         * number is [point], `[start, start]`.
         */
        fun <T : Comparable<T>> compare(
            value: T,
            op: String,
            start: T,
            end: T,
            point: Boolean,
        ): Boolean {
            val belowEnd = if (point) value <= end else value < end
            return when (op) {
                ">" -> !belowEnd
                ">=" -> value >= start
                "<" -> value < start
                "<=" -> belowEnd
                else -> value >= start && belowEnd
            }
        }

        // A word, keeping quoted parts together: city="San Francisco" is one term.
        // Possessive runs keep long terms from recursing once per character (StackOverflowError).
        private val term = Regex("""(?:[^\s"]++|"[^"]*+"?)++""")

        /** Names typed as `name=value` (unquoted) that aren't in [fields], so they were searched as text. */
        fun unknownFields(
            q: String?,
            fields: Collection<String>,
        ): List<String> =
            if (q.isNullOrBlank()) {
                emptyList()
            } else {
                term
                    .findAll(q)
                    .mapNotNull { filterToken.matchEntire(it.value)?.groupValues?.get(1) }
                    .filter { name -> fields.none { it.equals(name, ignoreCase = true) } }
                    .distinct()
                    .toList()
            }

        /**
         * `a b OR c` → [a b], [c]: a record matches if every term of any group matches.
         * Only bare upper-case OR/AND are operators; `or` and `"OR"` stay text.
         * Groups with nothing to match (e.g. a trailing `OR`) are dropped.
         */
        fun parseGroups(
            q: String?,
            fields: Collection<String>,
        ): List<AdminSearchQuery> {
            if (q.isNullOrBlank()) return emptyList()
            val groups = mutableListOf(mutableListOf<String>())
            // Each term is a condition; too many make a query SQLite refuses (expression tree too large)
            for (t in keptTerms(q)) {
                when (t) {
                    "OR" -> groups += mutableListOf<String>()
                    "AND" -> Unit
                    else -> groups.last() += t
                }
            }
            return groups
                .map { parseTerms(it, fields) }
                .filter { it.filters.isNotEmpty() || it.text.isNotBlank() }
        }

        /**
         * How well [value] matches a text filter, case-insensitively: [fuzzyRank] for `~`, else
         * 0 equals [text], 1 starts with it, 2 contains it, null no match.
         */
        fun textRank(
            value: String,
            filter: Filter,
        ): Int? {
            if (filter.fuzzy) return fuzzyRank(value, filter.value)
            val v = value.lowercase()
            val t = filter.value.lowercase()
            return when {
                v == t -> 0
                v.startsWith(t) -> 1
                v.contains(t) -> 2
                else -> null
            }
        }

        /**
         * How well [value] matches a `~` filter, case-insensitively: 0 contains [text] ("li" in "Berlin"),
         * 1 has its letters in order ("bn" in "Berlin"), 2 has them in any order ("li" in "Milan"),
         * null no match. Mirrors the database search in AdminCrudService.
         */
        fun fuzzyRank(
            value: String,
            text: String,
        ): Int? {
            val v = value.lowercase()
            val t = text.lowercase()
            var from = 0
            return when {
                v.contains(t) -> 0
                t.all { c -> v.indexOf(c, from).also { from = it + 1 } >= 0 } -> 1
                t.all { it in v } -> 2
                else -> null
            }
        }

        fun parse(
            q: String?,
            fields: Collection<String>,
        ): AdminSearchQuery =
            if (q.isNullOrBlank()) {
                AdminSearchQuery(emptyList(), "")
            } else {
                parseTerms(
                    term
                        .findAll(q)
                        .map {
                            it.value
                        }.toList(),
                    fields,
                )
            }

        // Only a whole term can be a filter, so "deliver to city=Berlin" stays literal text
        private fun parseTerms(
            terms: List<String>,
            fields: Collection<String>,
        ): AdminSearchQuery {
            val filters = mutableListOf<Filter>()
            val text =
                terms.filter { t ->
                    val match = filterToken.matchEntire(t) ?: return@filter true
                    val field = fields.firstOrNull { it.equals(match.groupValues[1], ignoreCase = true) } ?: return@filter true
                    val raw = match.groupValues[3]
                    val value = raw.removeSurrounding("\"")
                    // A bare "id=" (just picked from the suggestions) filters nothing yet
                    if (value.isNotBlank()) filters += Filter(field, value, match.groupValues[2], raw.startsWith("\""))
                    false
                }
            // Quotes left in the text only marked literal terms, so drop them before matching
            val words = text.map { it.replace("\"", "") }.filter { it.isNotBlank() }
            return AdminSearchQuery(filters, text.joinToString(" ").replace("\"", "").trim(), words)
        }
    }
}

package com.paleblueapps.springadmin.core

/**
 * A search box query split into `field=value` filters (e.g. `id=22 postalCode=94110`)
 * and the remaining free text. Text filters match values containing the text; `field~text`
 * matches values with all its letters in any order instead (`city~li` also finds Milan). Only names in [fields] count as filters (matched
 * case-insensitively); anything else, like `foo=bar`, stays part of the free text.
 * Values with spaces can be quoted: `city="San Francisco"`. Quoting the whole term,
 * `"city=san"`, searches for that literal text instead of filtering.
 *
 * [parseGroups] splits a query on upper-case `OR` into groups that each must match
 * fully; `AND` is optional since terms in a group already all have to match.
 */
data class AdminSearchQuery(
    val filters: List<Filter>,
    val text: String,
) {
    data class Filter(
        val field: String,
        val value: String,
        // "=" or "~" (letters in any order)
        val op: String = "=",
    ) {
        val fuzzy get() = op == "~"
    }

    companion object {
        // A whole term that is a filter: field=value, field~value or field="value with spaces"
        private val filterToken = Regex("""(\w+)([=~])("[^"]*"|[^\s"]*)""")

        // A word, keeping quoted parts together: city="San Francisco" is one term.
        // Possessive runs keep long terms from recursing once per character (StackOverflowError).
        private val term = Regex("""(?:[^\s"]++|"[^"]*+"?)++""")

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
            for (t in term.findAll(q).map { it.value }) {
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
                    val value = match.groupValues[3].removeSurrounding("\"")
                    // A bare "id=" (just picked from the suggestions) filters nothing yet
                    if (value.isNotBlank()) filters += Filter(field, value, match.groupValues[2])
                    false
                }
            // Quotes left in the text only marked literal terms, so drop them before matching
            return AdminSearchQuery(filters, text.joinToString(" ").replace("\"", "").trim())
        }
    }
}

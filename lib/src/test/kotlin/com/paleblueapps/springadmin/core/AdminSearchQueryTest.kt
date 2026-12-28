package com.paleblueapps.springadmin.core

import com.paleblueapps.springadmin.core.AdminSearchQuery.Filter
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AdminSearchQueryTest {
    private val fields = listOf("id", "postalCode", "city")

    @Test
    fun `splits filters from free text`() {
        val parsed = AdminSearchQuery.parse("valencia id=22 POSTALCODE=94110", fields)
        assertEquals(listOf(Filter("id", "22"), Filter("postalCode", "94110")), parsed.filters)
        assertEquals("valencia", parsed.text)
    }

    @Test
    fun `quoted values keep their spaces`() {
        val parsed = AdminSearchQuery.parse("city=\"San Francisco\"", fields)
        assertEquals(listOf(Filter("city", "San Francisco", quoted = true)), parsed.filters)
        assertEquals("", parsed.text)
    }

    @Test
    fun `unknown fields and empty values are not filters`() {
        val parsed = AdminSearchQuery.parse("foo=bar id=", fields)
        assertEquals(emptyList(), parsed.filters)
        assertEquals("foo=bar", parsed.text)
    }

    @Test
    fun `a quoted term is literal text, not a filter`() {
        val parsed = AdminSearchQuery.parse("\"city=san\"", fields)
        assertEquals(emptyList(), parsed.filters)
        assertEquals("city=san", parsed.text)
    }

    @Test
    fun `splits on upper-case OR and ignores AND`() {
        val groups = AdminSearchQuery.parseGroups("id=1 AND valencia OR city=\"San OR Jose\" OR", fields)
        assertEquals(2, groups.size)
        assertEquals(listOf(Filter("id", "1")), groups[0].filters)
        assertEquals("valencia", groups[0].text)
        assertEquals(listOf(Filter("city", "San OR Jose", quoted = true)), groups[1].filters)
    }

    @Test
    fun `lower-case or and quoted OR are plain text`() {
        val groups = AdminSearchQuery.parseGroups("black or white \"OR\"", fields)
        assertEquals(1, groups.size)
        assertEquals("black or white OR", groups[0].text)
    }

    @Test
    fun `fuzzy ranks contains, then in order, then any order`() {
        assertEquals(0, AdminSearchQuery.fuzzyRank("Berlin", "LI"))
        assertEquals(1, AdminSearchQuery.fuzzyRank("Berlin", "bn"))
        assertEquals(2, AdminSearchQuery.fuzzyRank("Milan", "li"))
        assertEquals(null, AdminSearchQuery.fuzzyRank("Paris", "li"))
    }

    @Test
    fun `text filters match by contains, ~ by letters in any order`() {
        val contains = AdminSearchQuery.parse("city=li", fields).filters.single()
        val fuzzy = AdminSearchQuery.parse("city~li", fields).filters.single()
        assertEquals(Filter("city", "li", "~"), fuzzy)
        assertEquals(0, AdminSearchQuery.textRank("LI", contains))
        assertEquals(1, AdminSearchQuery.textRank("Lisbon", contains))
        assertEquals(2, AdminSearchQuery.textRank("Berlin", contains))
        assertEquals(null, AdminSearchQuery.textRank("Milan", contains))
        assertEquals(2, AdminSearchQuery.textRank("Milan", fuzzy))
    }

    @Test
    fun `parses comparison operators`() {
        val parsed = AdminSearchQuery.parse("id>=2 id<5 id>1", fields)
        assertEquals(listOf(Filter("id", "2", ">="), Filter("id", "5", "<"), Filter("id", "1", ">")), parsed.filters)
    }

    @Test
    fun `null unquoted means no value, quoted it is text`() {
        val filters = AdminSearchQuery.parse("city=null id!=NULL postalCode=\"null\" city>null", fields).filters
        assertEquals(listOf(true, true, false, false), filters.map { it.isNull })
        assertEquals("!=", filters[1].op)
    }

    @Test
    fun `free text splits into words, a quoted phrase is one`() {
        assertEquals(listOf("wireless", "big mouse", "x"), AdminSearchQuery.parse("wireless \"big mouse\" id=1 x", fields).words)
    }

    @Test
    fun `finds unknown field names, not quoted ones`() {
        assertEquals(listOf("cty"), AdminSearchQuery.unknownFields("cty=berlin city=x \"foo=bar\" a OR cty>2", fields))
    }

    @Test
    fun `a partial date is a range`() {
        val day = java.time.LocalDate.parse("2026-02-03")
        assertEquals(day to day.plusDays(1), AdminSearchQuery.dateRange("2026-02-03", java.time.LocalDate::class.java))
        assertEquals(
            java.time.LocalDateTime.parse("2026-02-01T00:00") to java.time.LocalDateTime.parse("2026-03-01T00:00"),
            AdminSearchQuery.dateRange("2026-02", java.time.LocalDateTime::class.java),
        )
        assertEquals(null, AdminSearchQuery.dateRange("2026-02-03T10:00", java.time.LocalDate::class.java))
        assertEquals(null, AdminSearchQuery.dateRange("soon", java.time.LocalDate::class.java))
    }

    @Test
    fun `a full timestamp is that millisecond, with or without an offset`() {
        val instant = java.time.Instant.parse("2026-02-03T10:00:00Z")
        assertEquals(
            instant to instant.plusMillis(1),
            AdminSearchQuery.dateRange("2026-02-03T10:00:00Z", java.time.Instant::class.java),
        )
        val local = java.time.LocalDateTime.parse("2026-02-03T10:00:00.5")
        assertEquals(
            local to local.plusNanos(1_000_000),
            AdminSearchQuery.dateRange("2026-02-03T10:00:00.5", java.time.LocalDateTime::class.java),
        )
    }

    @Test
    fun `a date at the edge of what java time holds is not a date`() {
        for (raw in listOf("+999999999-12-31T23:59:59.999Z", "+999999999-12-31T23:59:59.999")) {
            assertEquals(null, AdminSearchQuery.dateRange(raw, java.time.Instant::class.java))
            assertEquals(null, AdminSearchQuery.dateRange(raw, java.time.LocalDateTime::class.java))
        }
    }

    @Test
    fun `a local time the clocks skip is not a date`() {
        val london = java.time.ZoneId.of("Europe/London")
        assertEquals(null, AdminSearchQuery.dateRange("2026-03-29T01:30", java.time.Instant::class.java, london))
        // The day itself is fine, and 23 hours long
        val (start, end) = AdminSearchQuery.dateRange("2026-03-29", java.time.Instant::class.java, london)!!
        assertEquals(
            23,
            java.time.Duration
                .between(start as java.time.Instant, end as java.time.Instant)
                .toHours(),
        )
    }

    @Test
    fun `a day whose own midnight the clocks skip is still that day`() {
        // Santiago jumps from 2026-09-05T23:59:59-04:00 to 2026-09-06T01:00-03:00, so the 6th starts at 01:00
        val santiago = java.time.ZoneId.of("America/Santiago")
        val (start, end) = AdminSearchQuery.dateRange("2026-09-06", java.time.Instant::class.java, santiago)!!
        assertEquals(java.time.Instant.parse("2026-09-06T04:00:00Z"), start)
        assertEquals(java.time.Instant.parse("2026-09-07T03:00:00Z"), end)
        // And the day before it ends there, rather than an hour late
        val (_, dayBeforeEnd) = AdminSearchQuery.dateRange("2026-09-05", java.time.Instant::class.java, santiago)!!
        assertEquals(start, dayBeforeEnd)
        // A time of day the clocks skip is still not a date
        assertEquals(null, AdminSearchQuery.dateRange("2026-09-06T00:30", java.time.Instant::class.java, santiago))
    }

    @Test
    fun `date boundaries use the first valid time when a clock jump straddles midnight`() {
        // Toronto jumped from 23:30 to 00:30, so adding the one-hour gap to midnight would lose 30 minutes.
        val toronto = java.time.ZoneId.of("America/Toronto")
        val type = java.time.OffsetDateTime::class.java
        val (start, end) = AdminSearchQuery.dateRange("1919-03-31", type, toronto)!!
        assertEquals(java.time.OffsetDateTime.parse("1919-03-31T00:30-04:00"), start)
        assertEquals(java.time.OffsetDateTime.parse("1919-04-01T00:00-04:00"), end)
        assertEquals(start, AdminSearchQuery.dateRange("1919-03-30", type, toronto)?.second)
    }

    @Test
    fun `compares against a range or a point`() {
        assertTrue(AdminSearchQuery.compare(5, "<=", 5, 5, point = true))
        assertFalse(AdminSearchQuery.compare(5, "<=", 3, 5, point = false))
        assertTrue(AdminSearchQuery.compare(5, ">", 3, 5, point = false))
        assertTrue(AdminSearchQuery.compare(4, "=", 3, 5, point = false))
    }

    @Test
    fun `a filter inside a quoted phrase stays text, with its spacing`() {
        val parsed = AdminSearchQuery.parse("\"deliver to city=Berlin  today\"", fields)
        assertEquals(emptyList(), parsed.filters)
        assertEquals("deliver to city=Berlin  today", parsed.text)
    }

    @Test
    fun `keeps terms within the condition budget`() {
        val letters = "abcdefghijklmnopqrstuvwxyz012345"
        val q = List(32) { "city~$letters" }.joinToString(" ")
        assertEquals(
            8,
            AdminSearchQuery
                .parseGroups(q, fields)
                .single()
                .filters.size,
        )
        assertTrue(AdminSearchQuery.tooManyTerms(q))
        assertFalse(AdminSearchQuery.tooManyTerms("city~$letters x"))
    }

    @Test
    fun `a very long term does not overflow the stack`() {
        val groups = AdminSearchQuery.parseGroups("a".repeat(100_000) + " city=" + "b".repeat(100_000), fields)
        assertEquals(1, groups.size)
        assertEquals(100_000, groups[0].text.length)
    }
}

package com.paleblueapps.springadminexample.example

import org.hamcrest.Matchers.containsString
import org.hamcrest.Matchers.not
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.springframework.test.context.jdbc.Sql
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.get
import java.nio.file.Files
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@SpringBootTest
@AutoConfigureMockMvc
@Sql(scripts = ["/data.sql"], executionPhase = Sql.ExecutionPhase.BEFORE_TEST_METHOD)
class AdminSearchFlowTest(
    @param:Autowired private val mockMvc: MockMvc,
) {
    @Test
    fun `a text filter matches values containing it, exact matches first`() {
        // Berlin and Dublin contain "li"; Milan only has the letters
        assertEquals(setOf("5", "16"), rowIds("/admin/address", "city=li", "address").toSet())
        // An exact match ranks above one that only contains the value
        assertEquals("16", rowIds("/admin/address", "city=dublin OR city=lin", "address").first())
    }

    @Test
    fun `a ~ filter matches letters in any order, ranked last`() {
        val ids = rowIds("/admin/address", "city~li", "address")
        assertTrue(ids.indexOf("5") in 0 until ids.indexOf("12"), "Berlin (contains li) before Milan (l and i, any order)")
    }

    @Test
    fun `filters by id`() {
        mockMvc.get("/admin/order") { param("q", "id=2") }.andExpect {
            content { string(containsString("ORD-2026-1002")) }
            content { string(not(containsString("ORD-2026-1001"))) }
        }
    }

    @Test
    fun `combines an enum filter with a linked record filter`() {
        // Field names and enum values are case-insensitive; customer matches by id
        mockMvc.get("/admin/order") { param("q", "STATUS=paid customer=2") }.andExpect {
            content { string(containsString("ORD-2026-1004")) }
            content { string(not(containsString("ORD-2026-1011"))) }
        }
    }

    @Test
    fun `combines a quoted filter with free text`() {
        mockMvc.get("/admin/address") { param("q", "city=\"San Francisco\" howard") }.andExpect {
            content { string(containsString("500 Howard St")) }
            content { string(not(containsString("742 Valencia St"))) }
        }
    }

    @Test
    fun `a ~ filter matches its letters in order`() {
        for (q in listOf("city~san", "city~aF")) {
            mockMvc.get("/admin/address") { param("q", q) }.andExpect {
                content { string(containsString("742 Valencia St")) }
                content { string(not(containsString("88 Bedford Ave"))) }
            }
        }
    }

    @Test
    fun `a value of the wrong type matches nothing`() {
        mockMvc.get("/admin/address") { param("q", "id=abc") }.andExpect {
            status { isOk() }
            content { string(not(containsString("742 Valencia St"))) }
        }
    }

    @Test
    fun `filters a linked records list`() {
        mockMvc.get("/admin/customer/1/rel/orders") { param("q", "id=2") }.andExpect {
            content { string(containsString("ORD-2026-1002")) }
            content { string(not(containsString("ORD-2026-1001"))) }
        }
    }

    @Test
    fun `OR matches either group and AND is optional`() {
        mockMvc.get("/admin/address") { param("q", "city=madrid OR city=berlin AND country=de") }.andExpect {
            content { string(containsString("Calle de Alcal")) }
            content { string(containsString("Torstra")) }
            content { string(not(containsString("14 Brick Lane"))) }
        }
    }

    @Test
    fun `OR works in a linked records list`() {
        mockMvc.get("/admin/customer/1/rel/orders") { param("q", "id=1 OR id=2") }.andExpect {
            content { string(containsString("ORD-2026-1001")) }
            content { string(containsString("ORD-2026-1002")) }
        }
    }

    @Test
    fun `list page offers field names for suggestions`() {
        mockMvc.get("/admin/address").andExpect {
            content { string(containsString("\"postalCode\"")) }
            content { string(containsString("id=\"search-suggestions\"")) }
            content { string(containsString("id=\"search-rules\"")) }
        }
    }

    @Test
    fun `a link filter given as text matches by label`() {
        assertEquals(listOf("1", "40"), rowIds("/admin/orderItem", "product=noise", "orderItem"))
        assertEquals(emptyList(), rowIds("/admin/orderItem", "product=Noie", "orderItem"))
    }

    @Test
    fun `a ~ link filter matches by label letters, best matches first`() {
        val ids = rowIds("/admin/orderItem", "product~Noie", "orderItem")
        // Noise-Cancelling Headphones has n…o…i…e in order, so its order items rank above
        // products that only have those letters somewhere
        assertEquals(listOf("1", "40"), ids.take(2))
        assertTrue(ids.size > 2)
    }

    private fun rowIds(
        url: String,
        q: String,
        entity: String,
    ): List<String> {
        val body =
            mockMvc
                .get(url) { param("q", q) }
                .andExpect { status { isOk() } }
                .andReturn()
                .response.contentAsString
        return Regex("href=\"/admin/$entity/(\\d+)\"")
            .findAll(body)
            .map { it.groupValues[1] }
            .distinct()
            .toList()
    }

    @Test
    fun `percent and underscore are literal, not wildcards`() {
        assertEquals(emptyList(), rowIds("/admin/address", "city=%", "address"))
        assertEquals(emptyList(), rowIds("/admin/address", "city=_", "address"))
    }

    @Test
    fun `relation lists rank best matches first`() {
        // Product 1's reviews: "Great, but pricey" (2) contains "at"; "Best headphones…" (1) only has the letters
        assertEquals(listOf("2", "1"), rowIds("/admin/product/1/rel/review.product", "title~at", "review"))
        assertEquals(listOf("2"), rowIds("/admin/product/1/rel/review.product", "title=at", "review"))
    }

    @Test
    fun `lists show linked records by label, linking to them`() {
        mockMvc
            .get("/admin/orderItem") { param("q", "id=1") }
            .andExpect {
                status { isOk() }
                content { string(containsString("href=\"/admin/product/1\"")) }
                content { string(containsString("Noise-Cancelling Headphones")) }
            }
    }

    @Test
    fun `a link filter whose matches all rank the same still lists them`() {
        // Every Olivia match is an exact substring, so there is nothing to rank by
        assertEquals(listOf("1", "2", "3"), rowIds("/admin/order", "customer=Olivia", "order"))
    }

    @Test
    fun `a link filter matches a name made of several fields`() {
        // First and last name are separate columns; the label joins them
        assertEquals(listOf("1", "2", "3"), rowIds("/admin/order", "customer=\"olivia bennett\"", "order"))
    }

    @Test
    fun `numbers compare`() {
        assertEquals(listOf("5", "29"), rowIds("/admin/product", "price>=1000", "product"))
        val underFortyFive = listOf(11, 17, 18, 28, 35, 37, 41, 44, 49, 50, 54, 55, 57, 58, 59, 60, 62, 68)
        assertEquals(underFortyFive.map { it.toString() }.toSet(), rowIds("/admin/product", "price<45", "product").toSet())
        assertEquals(listOf("3"), rowIds("/admin/product", "price=79.99", "product"))
    }

    @Test
    fun `a partial date covers its whole month or day`() {
        assertEquals(setOf("11", "17"), rowIds("/admin/order", "createdAt=2026-02", "order").toSet())
        assertEquals(setOf("2", "3"), rowIds("/admin/order", "createdAt=2026-01-26", "order").toSet())
        assertEquals(setOf("19"), rowIds("/admin/order", "createdAt>2026-03-24", "order").toSet())
        assertEquals(setOf("10", "14", "15", "19"), rowIds("/admin/order", "createdAt>=2026-03-24", "order").toSet())
        assertEquals(setOf("4", "21"), rowIds("/admin/order", "createdAt<=2026-01-03", "order").toSet())
        assertEquals(listOf("1"), rowIds("/admin/order", "createdAt=2026-01-25T19:50:13.947", "order"))
        assertEquals(listOf("2"), rowIds("/admin/order", "createdAt=\"2026-01-26 08:15:00\"", "order"))
    }

    @Test
    fun `null finds rows without a value, != null rows with one`() {
        assertEquals(setOf("4", "8", "12", "15"), rowIds("/admin/customer", "phone=null", "customer").toSet())
        assertEquals(11, rowIds("/admin/customer", "phone!=null", "customer").size)
    }

    @Test
    fun `!= excludes matches`() {
        val notDelivered = rowIds("/admin/order", "status!=delivered", "order")
        assertEquals(setOf("4", "6", "7", "9", "10", "11", "12", "14", "16", "18", "19"), notDelivered.toSet())
        assertFalse("5" in rowIds("/admin/address", "city!=berl", "address"))
        assertFalse(rowIds("/admin/orderItem", "product!=noise", "orderItem").any { it == "1" || it == "40" })
        assertEquals(
            setOf("7", "8", "10", "11", "14", "15", "17", "18", "19", "20", "22"),
            rowIds("/admin/order", "createdAt!=2026-01", "order").toSet(),
        )
    }

    @Test
    fun `each free text word can match a different field`() {
        // "wireless" is in the name, AUD-002 is the sku
        assertEquals(listOf("2"), rowIds("/admin/product", "wireless AUD-002", "product"))
        // A quoted phrase stays together
        assertEquals(emptyList(), rowIds("/admin/product", "\"wireless AUD-002\"", "product"))
    }

    @Test
    fun `a number in free text also finds that id`() {
        assertTrue("7" in rowIds("/admin/product", "7", "product"))
        assertEquals(listOf("7"), rowIds("/admin/product", "7 keyboard", "product"))
    }

    @Test
    fun `an operator a field can't use matches nothing`() {
        assertEquals(emptyList(), rowIds("/admin/address", "city>m", "address"))
        assertEquals(emptyList(), rowIds("/admin/order", "createdAt=soon", "order"))
        assertEquals(emptyList(), rowIds("/admin/order", "createdAt=+999999999-12-31T23:59:59.999Z", "order"))
    }

    @Test
    fun `explains parts of the query that can't work`() {
        fun problems(
            url: String,
            q: String,
        ) = mockMvc
            .get(url) { param("q", q) }
            .andReturn()
            .response.contentAsString
            .substringAfter("id=\"search-problems\"", "")
        assertTrue(
            problems(
                "/admin/order",
                "cust=olivia",
            ).contains("no field &quot;cust&quot;, so it was searched as text. Did you mean customer?"),
        )
        assertTrue(problems("/admin/address", "id=abc").contains("&quot;abc&quot; isn&#39;t a valid id."))
        assertTrue(problems("/admin/order", "status=lost").contains("Try pending, paid"))
        assertTrue(problems("/admin/order", "createdAt=soon").contains("isn&#39;t a date for createdAt"))
        assertTrue(problems("/admin/address", "city>m").contains("city can&#39;t use &gt;"))
        assertEquals("", problems("/admin/order", "status!=paid createdAt>=2026-02 phone \"a=b\""))
    }

    @Test
    fun `relation lists sorted in memory match like the database`() {
        // Sorting by a linked column filters in memory; it must agree with the database search
        fun both(q: String) =
            rowIds("/admin/order/2/rel/items", q, "orderItem").toSet() to
                rowIds("/admin/order/2/rel/items?sort=product", q, "orderItem").toSet()
        for (q in listOf("quantity>=2.5", "quantity>=3", "003", "3")) {
            val (db, memory) = both(q)
            assertEquals(db, memory, q)
        }
        assertEquals(emptySet(), both("quantity>=2.5").first)
        assertTrue("3" in both("003").first)
    }

    @Test
    fun `a relation list searched in the database or in memory takes the same fields`() {
        // Unsorted, reviews of product 1 are paged in the database; sorted by a linked column, in memory
        val url = "/admin/product/1/rel/review.product"
        for (q in listOf("product=1", "customer=1", "rating>=4", "title~at")) {
            assertEquals(rowIds(url, q, "review").toSet(), rowIds("$url?sort=customer", q, "review").toSet(), q)
        }
        assertEquals(setOf("1", "2"), rowIds("$url?sort=customer", "product=1", "review").toSet())
        mockMvc.get(url) { param("q", "product=1") }.andExpect {
            content { string(not(containsString("id=\"search-problems\""))) }
        }
    }

    @Test
    fun `a very long query searches its first terms instead of failing`() {
        mockMvc.get("/admin/product") { param("q", List(1050) { "x" }.joinToString(" ")) }.andExpect {
            status { isOk() }
            content { string(containsString("only its first terms were searched.")) }
        }
        // 32 terms of 32 letters each would be over 1000 conditions
        val letters = "abcdefghijklmnopqrstuvwxyz012345"
        mockMvc.get("/admin/product") { param("q", List(32) { "name~$letters" }.joinToString(" ")) }.andExpect {
            status { isOk() }
            content { string(containsString("only its first terms were searched.")) }
        }
        mockMvc
            .get(
                "/admin/product",
            ) { param("q", "name~" + (0x4e00 until 0x4e00 + 2000).map { it.toChar() }.joinToString("")) }
            .andExpect {
                status { isOk() }
            }
    }

    @Test
    fun `list page offers values for enum and yes-no fields`() {
        mockMvc.get("/admin/product").andExpect {
            content { string(containsString("\"active\":[\"yes\",\"no\"]")) }
        }
    }

    companion object {
        private val tempDirectory = Files.createTempDirectory("spring-admin-search-tests")
        private val databaseFile = tempDirectory.resolve("app.sqlite3")

        @JvmStatic
        @DynamicPropertySource
        fun registerProperties(registry: DynamicPropertyRegistry) {
            registry.add("spring.datasource.url") {
                "jdbc:sqlite:${databaseFile.toAbsolutePath()}?foreign_keys=on&date_class=TEXT"
            }
        }
    }
}

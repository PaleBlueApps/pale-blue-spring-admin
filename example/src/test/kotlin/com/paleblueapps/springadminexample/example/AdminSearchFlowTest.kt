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
    fun `filters by a text field, closest matches first`() {
        val html =
            mockMvc
                .get("/admin/address") { param("q", "postalCode=94110") }
                .andReturn()
                .response.contentAsString
        // 94110 contains the value; 94105 only has the same digits, so it comes after
        assertTrue(html.indexOf("742 Valencia St") in 0 until html.indexOf("500 Howard St"))
        assertFalse(html.contains("88 Bedford Ave"))
    }

    @Test
    fun `a text filter matches letters in any order, ranked last`() {
        val html =
            mockMvc
                .get("/admin/address") { param("q", "city=li") }
                .andReturn()
                .response.contentAsString
        val berlin = html.indexOf("Torstra")
        val milan = html.indexOf("Via Tortona 27")
        assertTrue(berlin >= 0 && milan > berlin, "Berlin (contains li) before Milan (l and i, any order)")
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
    fun `a text filter matches its letters in order`() {
        for (q in listOf("city=san", "city=aF")) {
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
        }
    }

    @Test
    fun `a link filter given as text matches by label, best matches first`() {
        val body =
            mockMvc
                .get("/admin/orderItem") { param("q", "product=Noie") }
                .andExpect { status { isOk() } }
                .andReturn()
                .response.contentAsString
        val ids =
            Regex("href=\"/admin/orderItem/(\\d+)\"")
                .findAll(body)
                .map { it.groupValues[1] }
                .distinct()
                .toList()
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
        assertEquals(listOf("2", "1"), rowIds("/admin/product/1/rel/review.product", "title=at", "review"))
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

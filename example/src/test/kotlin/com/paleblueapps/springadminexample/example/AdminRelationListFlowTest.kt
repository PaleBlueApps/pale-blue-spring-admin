package com.paleblueapps.springadminexample.example

import org.hamcrest.Matchers
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.springframework.test.context.jdbc.Sql
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.post
import java.nio.file.Files
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@SpringBootTest
@AutoConfigureMockMvc
@Sql(scripts = ["/data.sql"], executionPhase = Sql.ExecutionPhase.BEFORE_TEST_METHOD)
class AdminRelationListFlowTest(
    @param:Autowired private val mockMvc: MockMvc,
) {
    @Test
    fun `relation list renders bulk action controls`() {
        mockMvc
            .get("/admin/customer/1/rel/orders")
            .andExpect {
                status { isOk() }
                content { string(Matchers.containsString("name=\"action\"")) }
                content { string(Matchers.containsString("Delete selected")) }
                content { string(Matchers.containsString("class=\"row-selector")) }
            }
    }

    @Test
    fun `an empty linked list has no View all link`() {
        // Priya (7) has no orders; the link would lead nowhere
        mockMvc
            .get("/admin/customer/7")
            .andExpect {
                status { isOk() }
                content { string(Matchers.not(Matchers.containsString("/admin/customer/7/rel/orders"))) }
            }
    }

    @Test
    fun `detail page shows entities linking back without a mapped collection`() {
        mockMvc
            .get("/admin/customer/1")
            .andExpect {
                status { isOk() }
                content { string(Matchers.containsString("/admin/customer/1/rel/orders")) }
                content { string(Matchers.containsString("/admin/customer/1/rel/address.customer")) }
                content { string(Matchers.containsString("/admin/customer/1/rel/review.customer")) }
                content { string(Matchers.containsString("· customer")) }
                // column headers are spaced out, not raw field names
                content { string(Matchers.containsString(">Order Number</th>")) }
                content { string(Matchers.containsString(">Postal Code</th>")) }
                // Order.customer is already shown via Customer.orders (mappedBy), so no duplicate
                content { string(Matchers.not(Matchers.containsString("/rel/order.customer"))) }
                // linked reviews show the other side (product), linked to its page
                content { string(Matchers.containsString("href=\"/admin/product/1\"")) }
            }
    }

    @Test
    fun `inverse relation opens in the relation list`() {
        mockMvc
            .get("/admin/category/1/rel/product.category")
            .andExpect {
                status { isOk() }
                content { string(Matchers.containsString("/admin/product/4")) }
                content { string(Matchers.not(Matchers.containsString("/admin/product/5\""))) }
            }
    }

    @Test
    fun `a collection keeps its own order`() {
        // Customer.orders is @OrderBy("createdAt desc")
        val page =
            mockMvc
                .get("/admin/customer/1/rel/orders")
                .andReturn()
                .response.contentAsString
        val positions = listOf("ORD-2026-1002", "ORD-2026-1003", "ORD-2026-1001").map(page::indexOf)
        assertEquals(positions.sorted(), positions)
        assertTrue(positions.first() >= 0)
    }

    @Test
    fun `relation list search matches a linked record by its label`() {
        // Review 3 shows its product as "14\" Ultrabook"; review 1 is for headphones.
        // Without a sort the rows are paged in the database; sorting by the product column filters in memory.
        for (sort in listOf(null, "product")) {
            mockMvc
                .get("/admin/customer/1/rel/review.customer") {
                    param("q", "ultrabook")
                    sort?.let { param("sort", it) }
                }.andExpect {
                    status { isOk() }
                    content { string(Matchers.containsString("Fast and light")) }
                    content { string(Matchers.not(Matchers.containsString("Best headphones"))) }
                }
        }
    }

    @Test
    fun `sort and page links encode the search text`() {
        mockMvc
            .get("/admin/customer") { param("q", "a&b#c") }
            .andExpect { content { string(Matchers.containsString("q=a%26b%23c")) } }
    }

    @Test
    fun `a huge page number shows an empty page instead of failing`() {
        for (url in listOf("/admin/category/1/rel/product.category", "/admin/customer/1/rel/orders", "/admin/product")) {
            mockMvc.get(url) { param("page", "100000000") }.andExpect { status { isOk() } }
        }
        // Sorted by a date, which pages the rows in memory
        for (url in listOf("/admin/review", "/admin/customer/1/rel/review.customer")) {
            mockMvc
                .get(url) {
                    param("sort", "createdAt")
                    param("page", "100000000")
                }.andExpect { status { isOk() } }
        }
    }

    @Test
    fun `relation list sorts inherited LocalDateTime values descending`() {
        val content =
            mockMvc
                .get("/admin/customer/1/rel/orders") {
                    param("sort", "createdAt")
                    param("dir", "desc")
                }.andExpect {
                    status { isOk() }
                    content { string(Matchers.containsString("2026-01-26 08:15")) }
                }.andReturn()
                .response
                .contentAsString

        val tableBody = content.substringAfter("<tbody class=\"tbody\">")

        // stored as "2026-01-26 08:15:00.000", "2026-01-26 01:15:00" and "2026-01-25 19:50:13.947"
        assertTrue(tableBody.indexOf(">ORD-2026-1002</span") < tableBody.indexOf(">ORD-2026-1003</span"))
        assertTrue(tableBody.indexOf(">ORD-2026-1003</span") < tableBody.indexOf(">ORD-2026-1001</span"))
    }

    @Test
    fun `relation list selected items can flow to existing delete confirmation`() {
        mockMvc
            .post("/admin/order/actions") {
                param("action", "delete")
                param("selectedIds", "1", "2")
            }.andExpect {
                status { is3xxRedirection() }
                redirectedUrl("/admin/order/delete")
                flash { attribute("selectedIds", listOf("1", "2")) }
            }
    }

    companion object {
        private val tempDirectory = Files.createTempDirectory("spring-admin-relation-tests")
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

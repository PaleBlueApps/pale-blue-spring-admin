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
import org.springframework.test.web.servlet.MockHttpServletRequestDsl
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.post
import java.nio.file.Files
import kotlin.test.assertEquals

// Order items are an @AdminInline on Order.items, edited in the order's form like a Django inline
@SpringBootTest
@AutoConfigureMockMvc
@Sql(scripts = ["/data.sql"], executionPhase = Sql.ExecutionPhase.BEFORE_TEST_METHOD)
class AdminInlineFlowTest(
    @param:Autowired private val mockMvc: MockMvc,
) {
    // Order 2 has items 2 (product 8, qty 1, 49.99) and 3 (product 5, qty 3, 1199.00)
    private fun MockHttpServletRequestDsl.order2() {
        param("orderNumber", "ORD-2026-1002")
        param("customer", "1")
        param("status", "DELIVERED")
        param("shippingAddress", "1")
        param("createdAt", "2026-01-26T08:15")
    }

    private fun MockHttpServletRequestDsl.row(
        i: Int,
        id: String?,
        product: String,
        quantity: String,
        unitPrice: String,
        delete: Boolean = false,
    ) {
        id?.let { param("items-$i-_id", it) }
        param("items-$i-product", product)
        param("items-$i-quantity", quantity)
        param("items-$i-unitPrice", unitPrice)
        if (delete) param("items-$i-_delete", "true")
    }

    // "quantity × product" for each of the order's items, from the order item list
    private fun items(order: String): List<String> {
        val body =
            mockMvc
                .get("/admin/orderItem") {
                    param("q", "order=$order")
                    param("sort", "id")
                }.andReturn()
                .response.contentAsString
        return Regex("""href="/admin/orderItem/(\d+)"""")
            .findAll(body)
            .map { it.groupValues[1] }
            .distinct()
            .toList()
    }

    private fun quantity(item: String): String? {
        val body =
            mockMvc
                .get("/admin/orderItem/$item")
                .andReturn()
                .response.contentAsString
        return Regex("""<input[^>]*name="quantity"[^>]*value="([^"]*)"""").find(body)?.groupValues?.get(1)
    }

    @Test
    fun `the order form lists its items to edit, with a blank row and a way to add more`() {
        mockMvc.get("/admin/order/2").andExpect {
            status { isOk() }
            content { string(containsString("name=\"items-0-_id\" value=\"2\"")) }
            content { string(containsString("name=\"items-1-_id\" value=\"3\"")) }
            content { string(containsString("name=\"items-1-_delete\"")) }
            content { string(containsString("name=\"items-2-product\"")) }
            content { string(containsString("name=\"items-ROWINDEX-product\"")) }
            content { string(containsString("+ Add another Order item")) }
            // The link back to the order is implied
            content { string(not(containsString("name=\"items-0-order\""))) }
            // Not listed again as a read-only related table
            content { string(not(containsString("/admin/order/2/rel/items"))) }
        }
    }

    @Test
    fun `saving the order updates, deletes and adds its items`() {
        mockMvc
            .post("/admin/order/2") {
                order2()
                row(0, "2", "8", "4", "49.99")
                row(1, "3", "5", "3", "1199.00", delete = true)
                row(2, null, "1", "2", "249.00")
                // A blank row left alone
                row(3, null, "", "", "")
            }.andExpect {
                status { is3xxRedirection() }
                flash { attribute("message", containsString("was saved successfully.")) }
            }
        val ids = items("2")
        assertEquals(2, ids.size)
        assertEquals("2", ids.first())
        assertEquals("4", quantity("2"))
        mockMvc.get("/admin/orderItem/3").andExpect { status { isNotFound() } }
    }

    @Test
    fun `creating an order creates its items`() {
        mockMvc
            .post("/admin/order") {
                param("orderNumber", "ORD-NEW")
                param("customer", "2")
                param("status", "PAID")
                param("createdAt", "2026-04-01T10:00")
                row(0, null, "1", "1", "249.00")
                row(1, null, "8", "2", "49.99")
            }.andExpect {
                status { is3xxRedirection() }
                flash { attribute("message", containsString("was created successfully.")) }
            }
        assertEquals(2, items("ORD-NEW").size)
    }

    @Test
    fun `an item of another order can't be edited through this one`() {
        // Item 1 belongs to order 1
        mockMvc
            .post("/admin/order/2") {
                order2()
                row(0, "1", "1", "9", "1.00")
            }.andExpect {
                status { is3xxRedirection() }
                flash { attribute("error", containsString("is not part of this record")) }
            }
        assertEquals("1", quantity("1"))
        assertEquals(listOf("1"), items("1"))
    }

    @Test
    fun `a bad item saves nothing, not even the order`() {
        mockMvc
            .post("/admin/order/2") {
                order2()
                param("orderNumber", "ORD-CHANGED")
                row(0, null, "1", "lots", "249.00")
            }.andExpect {
                status { is3xxRedirection() }
                flash { attribute("error", containsString("quantity")) }
            }
        mockMvc.get("/admin/order/2").andExpect { content { string(not(containsString("ORD-CHANGED"))) } }
    }

    @Test
    fun `two items for the same product explain the refusal instead of failing`() {
        mockMvc
            .post("/admin/order/2") {
                order2()
                row(0, "2", "8", "1", "49.99")
                row(1, null, "8", "1", "1.00")
            }.andExpect {
                status { is3xxRedirection() }
                flash { attribute("error", containsString("UNIQUE constraint failed: order_items.order_id, order_items.product_id")) }
            }
        assertEquals(listOf("2", "3"), items("2"))
    }

    @Test
    fun `a new row with false typed in is not mistaken for a blank one`() {
        mockMvc
            .post("/admin/order/2") {
                order2()
                row(0, null, "", "false", "")
            }.andExpect {
                // Saved as a row, so it's checked: before, it was silently dropped and the save "succeeded"
                status { is3xxRedirection() }
                flash { attribute("error", "product is required.") }
            }
    }

    companion object {
        private val tempDirectory = Files.createTempDirectory("spring-admin-inline-tests")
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

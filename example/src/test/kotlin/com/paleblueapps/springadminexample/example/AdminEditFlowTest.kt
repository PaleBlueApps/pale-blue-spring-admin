package com.paleblueapps.springadminexample.example

import org.hamcrest.Matchers
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.mock.web.MockHttpSession
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.springframework.test.context.jdbc.Sql
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.post
import java.nio.file.Files

@SpringBootTest
@AutoConfigureMockMvc
@Sql(scripts = ["/data.sql"], executionPhase = Sql.ExecutionPhase.BEFORE_TEST_METHOD)
class AdminEditFlowTest(
    @param:Autowired private val mockMvc: MockMvc,
) {
    @Test
    fun `detail page renders editable pre-populated form`() {
        mockMvc
            .get("/admin/customer/1")
            .andExpect {
                status { isOk() }
                content { string(Matchers.containsString("<form id=\"entity-edit-form\" action=\"/admin/customer/1\" method=\"post\">")) }
                content { string(Matchers.containsString("name=\"firstName\"")) }
                content { string(Matchers.containsString("value=\"Olivia\"")) }
                content { string(Matchers.containsString("value=\"olivia.bennett@example.com\"")) }
            }
    }

    @Test
    fun `detail page fills datetime inputs even when seconds are zero`() {
        // review 1 was created at 2026-02-02 10:12:00; LocalDateTime.toString() omits ":00"
        mockMvc
            .get("/admin/review/1")
            .andExpect {
                status { isOk() }
                content { string(Matchers.containsString("value=\"2026-02-02T10:12\"")) }
            }
    }

    @Test
    fun `create page renders shared form with create action and hidden generated id`() {
        mockMvc
            .get("/admin/customer/new")
            .andExpect {
                status { isOk() }
                content { string(Matchers.containsString("<form id=\"entity-edit-form\" action=\"/admin/customer\" method=\"post\">")) }
                content { string(Matchers.containsString(">Create<")) }
                content { string(Matchers.not(Matchers.containsString("name=\"id\""))) }
                content { string(Matchers.not(Matchers.containsString(">Delete<"))) }
            }
    }

    @Test
    fun `a linked record field offers to add a new one in a popup`() {
        mockMvc.get("/admin/order/new").andExpect {
            content { string(Matchers.containsString("href=\"/admin/address/new?_popup=1\"")) }
            content { string(Matchers.containsString("data-add-related=\"field-shippingAddress\"")) }
        }
    }

    @Test
    fun `a linked record is a search box showing only the chosen record`() {
        // Order 1 is Olivia Bennett's; other customers aren't loaded into the page
        mockMvc.get("/admin/order/1").andExpect {
            content { string(Matchers.containsString("<input type=\"hidden\" name=\"customer\" value=\"1\" data-autocomplete-value")) }
            content { string(Matchers.containsString("value=\"Olivia Bennett\"")) }
            content { string(Matchers.containsString("data-url=\"/admin/_autocomplete/customer\"")) }
            content { string(Matchers.not(Matchers.containsString("Liam Carter"))) }
        }
    }

    @Test
    fun `the search box finds records by the list's search, twenty at a time`() {
        mockMvc.get("/admin/_autocomplete/product") { param("term", "wireless") }.andExpect {
            status { isOk() }
            // Matched in the name, or like the headphones, in the description
            jsonPath("$.results[*].label") { value(Matchers.hasItems("True Wireless Earbuds", "Wireless Mouse")) }
            jsonPath("$.results[0].id") { exists() }
            jsonPath("$.more") { value(false) }
        }
        mockMvc.get("/admin/_autocomplete/orderItem").andExpect {
            jsonPath("$.results.length()") { value(20) }
            jsonPath("$.more") { value(true) }
        }
        mockMvc.get("/admin/_autocomplete/nope").andExpect { status { isNotFound() } }
    }

    @Test
    fun `the popup add form shows just the form and keeps the popup flag`() {
        mockMvc.get("/admin/customer/new") { param("_popup", "1") }.andExpect {
            status { isOk() }
            content { string(Matchers.containsString("<input type=\"hidden\" name=\"_popup\" value=\"1\" />")) }
            content { string(Matchers.containsString("onclick=\"window.close()\"")) }
            content { string(Matchers.not(Matchers.containsString("id=\"theme-toggle\""))) }
            content { string(Matchers.not(Matchers.containsString("<aside"))) }
        }
    }

    @Test
    fun `creating from a popup hands the new record back to the opener`() {
        mockMvc
            .post("/admin/customer") {
                param("_popup", "1")
                param("firstName", "Grace")
                param("lastName", "Hopper")
                param("email", "grace.popup@example.com")
                param("loyaltyPoints", "0")
            }.andExpect {
                status { isOk() }
                content { string(Matchers.containsString("type: \"sda-added\"")) }
                content { string(Matchers.containsString("label: \"Grace Hopper\"")) }
                content { string(Matchers.containsString("id: \"16\"")) }
            }
    }

    @Test
    fun `a popup create that fails returns to the popup form`() {
        mockMvc
            .post("/admin/customer") {
                param("_popup", "1")
                param("firstName", "Invalid")
                param("lastName", "Customer")
                param("email", "invalid.popup@example.com")
                param("loyaltyPoints", "not-a-number")
            }.andExpect {
                status { is3xxRedirection() }
                redirectedUrl("/admin/customer/new?_popup=1")
            }
    }

    @Test
    fun `create persists new entity and redirects to detail page`() {
        mockMvc
            .post("/admin/customer") {
                param("firstName", "Grace")
                param("lastName", "Hopper")
                param("email", "grace.hopper@example.com")
                param("loyaltyPoints", "45")
            }.andExpect {
                status { is3xxRedirection() }
                redirectedUrlPattern("/admin/customer/*")
                flash { attribute("message", Matchers.containsString("was created successfully.")) }
            }

        mockMvc
            .get("/admin/customer")
            .andExpect {
                content { string(Matchers.containsString("Hopper")) }
                content { string(Matchers.containsString("grace.hopper@example.com")) }
            }
    }

    @Test
    fun `create rejects invalid values and shows error`() {
        mockMvc
            .post("/admin/customer") {
                param("firstName", "Invalid")
                param("lastName", "Customer")
                param("email", "invalid.customer@example.com")
                param("loyaltyPoints", "not-a-number")
            }.andExpect {
                status { is3xxRedirection() }
                redirectedUrl("/admin/customer/new")
                flash { attribute("error", "Invalid value for loyaltyPoints: not-a-number") }
            }
    }

    @Test
    fun `save updates scalar fields`() {
        mockMvc
            .post("/admin/customer/1") {
                param("id", "1")
                param("firstName", "Olivia")
                param("lastName", "Bennett-Hale")
                param("email", "olivia.hale@example.com")
                param("loyaltyPoints", "1500")
            }.andExpect {
                status { is3xxRedirection() }
                redirectedUrl("/admin/customer/1")
                flash { attribute("message", "The Customer \"1\" was saved successfully.") }
            }

        mockMvc
            .get("/admin/customer/1")
            .andExpect {
                content { string(Matchers.containsString("value=\"Bennett-Hale\"")) }
                content { string(Matchers.containsString("value=\"olivia.hale@example.com\"")) }
                content { string(Matchers.containsString("value=\"1500\"")) }
            }
    }

    @Test
    fun `save updates many to one relation through dropdown`() {
        mockMvc
            .post("/admin/product/1") {
                param("id", "1")
                param("sku", "AUD-001")
                param("name", "Noise-Cancelling Headphones")
                param("price", "249.00")
                param("stockQuantity", "42")
                param("active", "true")
                param("category", "2")
            }.andExpect {
                status { is3xxRedirection() }
                redirectedUrl("/admin/product/1")
                flash { attribute("message", "The Product \"1\" was saved successfully.") }
            }

        mockMvc
            .get("/admin/product/1")
            .andExpect {
                content { string(Matchers.containsString("name=\"category\" value=\"2\" data-autocomplete-value")) }
                content { string(Matchers.containsString("value=\"Computers\"")) }
            }
    }

    @Test
    fun `save reads the checkbox value posted after its hidden fallback`() {
        fun saveActive(vararg values: String) =
            mockMvc
                .post("/admin/product/1") {
                    param("id", "1")
                    param("sku", "AUD-001")
                    param("name", "Noise-Cancelling Headphones")
                    param("price", "249.00")
                    param("stockQuantity", "42")
                    param("active", *values)
                    param("category", "1")
                }.andExpect { flash { attribute("message", "The Product \"1\" was saved successfully.") } }

        val checked = Matchers.matchesRegex("(?s).*name=\"active\"\\s+value=\"true\"[^>]*checked=\"checked\".*")
        saveActive("false")
        mockMvc.get("/admin/product/1").andExpect { content { string(Matchers.not(checked)) } }
        saveActive("false", "true")
        mockMvc.get("/admin/product/1").andExpect { content { string(checked) } }
    }

    @Test
    fun `save keeps seconds and milliseconds of date-times`() {
        mockMvc
            .post("/admin/review/1") {
                param("id", "1")
                param("product", "1")
                param("customer", "1")
                param("rating", "5")
                param("title", "Great")
                param("createdAt", "2026-02-02T10:12:34.567")
            }.andExpect { flash { attribute("message", "The Review \"1\" was saved successfully.") } }

        mockMvc
            .get("/admin/review/1")
            .andExpect { content { string(Matchers.containsString("value=\"2026-02-02T10:12:34.567\"")) } }
    }

    @Test
    fun `a not-null text can be left blank, other not-null fields cannot`() {
        mockMvc.get("/admin/product/1").andExpect {
            content { string(Matchers.matchesPattern("(?s).*<input[^>]*name=\"price\"[^>]*required.*")) }
            content { string(Matchers.not(Matchers.matchesPattern("(?s).*<input[^>]*name=\"name\"[^>]*required.*"))) }
        }
        mockMvc.post("/admin/product/1") { param("name", "") }.andExpect {
            status { is3xxRedirection() }
            flash { attribute("error", Matchers.nullValue()) }
        }
        mockMvc.get("/admin/product/1").andExpect {
            content { string(Matchers.matchesPattern("(?s).*<input[^>]*name=\"name\"[^>]*value=\"\".*")) }
        }
    }

    @Test
    fun `create rejects missing required relation and shows error`() {
        mockMvc
            .post("/admin/product") {
                param("sku", "MISC-001")
                param("name", "Uncategorised product")
                param("price", "9.99")
                param("stockQuantity", "1")
            }.andExpect {
                status { is3xxRedirection() }
                redirectedUrl("/admin/product/new")
                flash { attribute("error", "category is required.") }
            }
    }

    @Test
    fun `malformed and missing ids return not found`() {
        for (id in listOf("abc", "99999999999999", "99999")) {
            for (url in listOf("/admin/customer/$id", "/admin/customer/$id/delete", "/admin/customer/$id/rel/orders")) {
                mockMvc.get(url).andExpect { status { isNotFound() } }
            }
        }
    }

    @Test
    fun `saving a missing record shows an error on the entity list`() {
        for (id in listOf("abc", "99999")) {
            val result =
                mockMvc
                    .post("/admin/customer/$id") {
                        param("firstName", "Olivia")
                        param("lastName", "Bennett")
                        param("email", "olivia.bennett@example.com")
                        param("loyaltyPoints", "0")
                    }.andExpect {
                        status { is3xxRedirection() }
                        redirectedUrl("/admin/customer")
                    }.andReturn()

            mockMvc
                .get("/admin/customer") {
                    session = result.request.getSession(false) as MockHttpSession
                }.andExpect {
                    status { isOk() }
                    content { string(Matchers.containsString("Customer &quot;$id&quot; does not exist.")) }
                }
        }
    }

    @Test
    fun `save rejects invalid values and shows error`() {
        mockMvc
            .post("/admin/customer/1") {
                param("id", "1")
                param("firstName", "Olivia")
                param("lastName", "Bennett")
                param("email", "olivia.bennett@example.com")
                param("loyaltyPoints", "not-a-number")
            }.andExpect {
                status { is3xxRedirection() }
                redirectedUrl("/admin/customer/1")
                flash { attribute("error", "Invalid value for loyaltyPoints: not-a-number") }
            }
    }

    companion object {
        private val tempDirectory = Files.createTempDirectory("spring-admin-edit-tests")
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

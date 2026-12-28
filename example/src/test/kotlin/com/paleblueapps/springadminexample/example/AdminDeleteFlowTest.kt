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

@SpringBootTest
@AutoConfigureMockMvc
@Sql(scripts = ["/data.sql"], executionPhase = Sql.ExecutionPhase.BEFORE_TEST_METHOD)
class AdminDeleteFlowTest(
    @param:Autowired private val mockMvc: MockMvc,
) {
    @Test
    fun `delete confirmation shows selected object details`() {
        mockMvc
            .get("/admin/customer/1/delete")
            .andExpect {
                status { isOk() }
                content { string(Matchers.containsString("Are you sure you want to delete the following Customer?")) }
                content { string(Matchers.containsString("Olivia Bennett")) }
            }
    }

    @Test
    fun `delete confirmation removes object and redirects to list`() {
        mockMvc
            .post("/admin/customer/15/delete")
            .andExpect {
                status { is3xxRedirection() }
                redirectedUrl("/admin/customer")
                flash { attribute("message", "The Customer \"15\" was deleted successfully.") }
            }

        mockMvc
            .get("/admin/customer/15")
            .andExpect {
                status { isNotFound() }
            }
    }

    @Test
    fun `delete handles already missing objects gracefully`() {
        mockMvc
            .post("/admin/customer/999/delete")
            .andExpect {
                status { is3xxRedirection() }
                redirectedUrl("/admin/customer")
                flash { attribute("error", "The Customer \"999\" no longer exists.") }
            }
    }

    @Test
    fun `bulk action redirects to delete confirmation with selected ids`() {
        mockMvc
            .post("/admin/customer/actions") {
                param("action", "delete")
                param("selectedIds", "1", "2")
            }.andExpect {
                status { is3xxRedirection() }
                redirectedUrl("/admin/customer/delete")
                flash { attribute("selectedIds", listOf("1", "2")) }
            }
    }

    @Test
    fun `bulk delete confirmation shows selected objects`() {
        mockMvc
            .get("/admin/customer/delete") {
                flashAttrs = linkedMapOf("selectedIds" to listOf("1", "2"))
            }.andExpect {
                status { isOk() }
                content { string(Matchers.containsString("Delete")) }
                content { string(Matchers.containsString("Olivia Bennett")) }
                content { string(Matchers.containsString("Liam Carter")) }
                content { string(Matchers.containsString("name=\"selection\" value=\"1\n2\"")) }
            }
    }

    @Test
    fun `bulk delete confirmation without a selection returns bad request`() {
        mockMvc.get("/admin/customer/delete").andExpect { status { isBadRequest() } }
    }

    @Test
    fun `a selected id with a line break in it stays one id`() {
        // "13\n14" encoded: one id that matches no customer, not customers 13 and 14
        mockMvc.post("/admin/customer/delete") { param("selection", "13%0A14") }
        mockMvc.get("/admin/customer/13").andExpect { status { isOk() } }
        mockMvc.get("/admin/customer/14").andExpect { status { isOk() } }
    }

    @Test
    fun `bulk delete removes selected objects and reports result`() {
        mockMvc
            .post("/admin/customer/delete") {
                // As the confirmation page sends them: one field, one id per line
                param("selection", "13\n14")
            }.andExpect {
                status { is3xxRedirection() }
                redirectedUrl("/admin/customer")
                flash { attribute("message", "Successfully deleted 2 customer records.") }
            }

        mockMvc
            .get("/admin/customer/13")
            .andExpect {
                status { isNotFound() }
            }

        mockMvc
            .get("/admin/customer/14")
            .andExpect {
                status { isNotFound() }
            }
    }

    @Test
    fun `bulk action requires selection`() {
        mockMvc
            .post("/admin/customer/actions") {
                param("action", "delete")
            }.andExpect {
                status { is3xxRedirection() }
                redirectedUrl("/admin/customer")
                flash { attribute("error", "Items must be selected in order to perform actions on them. No items have been changed.") }
            }
    }

    @Test
    fun `bulk action can target all matching records across pages`() {
        mockMvc
            .post("/admin/customer/actions") {
                param("action", "delete")
                param("selectAllMatching", "true")
                param("q", "example.net")
            }.andExpect {
                status { is3xxRedirection() }
                redirectedUrl("/admin/customer/delete")
                flash { attribute("selectedIds", listOf("3", "9", "12")) }
            }
    }

    @Test
    fun `select all on a linked records list picks only that record's rows`() {
        // Olivia (1) wrote reviews 1 and 3; the list sends her, not every id
        mockMvc.get("/admin/customer/1/rel/review.customer").andExpect {
            content { string(Matchers.containsString("name=\"parentId\" value=\"1\"")) }
            content { string(Matchers.not(Matchers.containsString("class=\"all-row-selector\""))) }
        }
        mockMvc
            .post("/admin/review/actions") {
                param("action", "delete")
                param("selectAllMatching", "true")
                param("parentEntity", "customer")
                param("parentId", "1")
                param("rel", "review.customer")
            }.andExpect {
                redirectedUrl("/admin/review/delete")
                flash { attribute("selectedIds", listOf("1", "3")) }
            }
    }

    companion object {
        private val tempDirectory = Files.createTempDirectory("spring-admin-tests")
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

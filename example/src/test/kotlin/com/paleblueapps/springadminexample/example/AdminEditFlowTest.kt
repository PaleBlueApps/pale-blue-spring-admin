package com.paleblueapps.springadminexample.example

import org.hamcrest.Matchers
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.springframework.test.context.jdbc.Sql
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.post
import java.nio.file.Files
import kotlin.test.assertEquals

@SpringBootTest
@AutoConfigureMockMvc
@Sql(scripts = ["/data.sql"], executionPhase = Sql.ExecutionPhase.BEFORE_TEST_METHOD)
class AdminEditFlowTest(
    @param:Autowired private val mockMvc: MockMvc,
) {
    @Test
    fun `detail page renders editable pre-populated form`() {
        mockMvc
            .get("/admin/user/1")
            .andExpect {
                status { isOk() }
                content { string(Matchers.containsString("<form id=\"entity-edit-form\" action=\"/admin/user/1\" method=\"post\">")) }
                content { string(Matchers.containsString("name=\"username\"")) }
                content { string(Matchers.containsString("value=\"john_doe\"")) }
                content { string(Matchers.containsString("value=\"john@example.com\"")) }
            }
    }

    @Test
    fun `create page renders shared form with create action and hidden generated id`() {
        mockMvc
            .get("/admin/user/new")
            .andExpect {
                status { isOk() }
                content { string(Matchers.containsString("<form id=\"entity-edit-form\" action=\"/admin/user\" method=\"post\">")) }
                content { string(Matchers.containsString(">Create<")) }
                content { string(Matchers.not(Matchers.containsString("name=\"id\""))) }
                content { string(Matchers.not(Matchers.containsString(">Delete<"))) }
            }
    }

    @Test
    fun `create persists new entity and redirects to detail page`() {
        mockMvc
            .post("/admin/user") {
                param("username", "new_user")
                param("email", "new.user@example.com")
                param("age", "45")
            }.andExpect {
                status { is3xxRedirection() }
                redirectedUrlPattern("/admin/user/*")
                flash { attribute("message", Matchers.containsString("was created successfully.")) }
            }

        mockMvc
            .get("/admin/user")
            .andExpect {
                content { string(Matchers.containsString("new_user")) }
                content { string(Matchers.containsString("new.user@example.com")) }
            }
    }

    @Test
    fun `create rejects invalid values and shows error`() {
        mockMvc
            .post("/admin/user") {
                param("username", "invalid_user")
                param("email", "invalid.user@example.com")
                param("age", "not-a-number")
            }.andExpect {
                status { is3xxRedirection() }
                redirectedUrl("/admin/user/new")
                flash { attribute("error", "Invalid value for age: not-a-number") }
            }
    }

    @Test
    fun `save updates scalar fields`() {
        mockMvc
            .post("/admin/user/1") {
                param("id", "1")
                param("username", "john_updated")
                param("email", "john.updated@example.com")
                param("age", "40")
            }.andExpect {
                status { is3xxRedirection() }
                redirectedUrl("/admin/user/1")
                flash { attribute("message", "The User \"1\" was saved successfully.") }
            }

        mockMvc
            .get("/admin/user/1")
            .andExpect {
                content { string(Matchers.containsString("value=\"john_updated\"")) }
                content { string(Matchers.containsString("value=\"john.updated@example.com\"")) }
                content { string(Matchers.containsString("value=\"40\"")) }
            }
    }

    @Test
    fun `save updates many to one relation through dropdown`() {
        mockMvc
            .post("/admin/post/1") {
                param("id", "1")
                param("title", "First Post")
                param("content", "Welcome to the example application!")
                param("user", "2")
            }.andExpect {
                status { is3xxRedirection() }
                redirectedUrl("/admin/post/1")
                flash { attribute("message", "The Post \"1\" was saved successfully.") }
            }

        mockMvc
            .get("/admin/post/1")
            .andExpect {
                content { string(Matchers.containsString("name=\"user\"")) }
                content { string(Matchers.containsString("selected=\"selected\"")) }
                content { string(Matchers.containsString("alice_smith</option>")) }
            }
    }

    @Test
    fun `create rejects missing required relation and shows error`() {
        mockMvc
            .post("/admin/post") {
                param("title", "Missing author")
                param("content", "Post without relation")
            }.andExpect {
                status { is3xxRedirection() }
                redirectedUrl("/admin/post/new")
                flash { attribute("error", "user is required.") }
            }
    }

    @Test
    fun `save stores a ticked checkbox`() {
        val form = mockMvc.get("/admin/board/1").andReturn().response.contentAsString

        mockMvc
            .post("/admin/board/1") {
                param("id", "1")
                param("name", "Promies")
                param("archived", *submittedValues(form, "archived", chosen = "true").toTypedArray())
                param("owner", *submittedValues(form, "owner", chosen = "").toTypedArray())
            }.andExpect {
                status { is3xxRedirection() }
                flash { attribute("message", "The Board \"1\" was saved successfully.") }
            }

        mockMvc
            .get("/admin/board/1")
            .andExpect {
                content { string(Matchers.containsString("checked=\"checked\"")) }
            }
    }

    @Test
    fun `save stores a chosen optional relation`() {
        val form = mockMvc.get("/admin/board/1").andReturn().response.contentAsString

        mockMvc
            .post("/admin/board/1") {
                param("id", "1")
                param("name", "Promies")
                param("archived", *submittedValues(form, "archived", chosen = null).toTypedArray())
                param("owner", *submittedValues(form, "owner", chosen = "2").toTypedArray())
            }.andExpect {
                status { is3xxRedirection() }
                flash { attribute("message", "The Board \"1\" was saved successfully.") }
            }

        val saved = mockMvc.get("/admin/board/1").andReturn().response.contentAsString
        val selectedOption = Regex("""<option\s+value="([^"]*)"\s+selected="selected"\s*>""").find(saved)

        assertEquals("2", selectedOption?.groupValues?.get(1))
    }

    /**
     * The values a browser would submit for [field], in document order: every hidden fallback,
     * plus [chosen] for the control the user interacted with (null when it submits nothing).
     */
    private fun submittedValues(
        form: String,
        field: String,
        chosen: String?,
    ): List<String> =
        Regex("""<(input|select)\b[^>]*>""", RegexOption.DOT_MATCHES_ALL)
            .findAll(form)
            .map { it.value }
            .filter { tag -> tag.contains("name=\"$field\"") }
            .mapNotNull { tag ->
                if (tag.contains("type=\"hidden\"")) {
                    Regex("""value="([^"]*)"""").find(tag)?.groupValues?.get(1).orEmpty()
                } else {
                    chosen
                }
            }.toList()

    @Test
    fun `save rejects invalid values and shows error`() {
        mockMvc
            .post("/admin/user/1") {
                param("id", "1")
                param("username", "john_doe")
                param("email", "john@example.com")
                param("age", "not-a-number")
            }.andExpect {
                status { is3xxRedirection() }
                redirectedUrl("/admin/user/1")
                flash { attribute("error", "Invalid value for age: not-a-number") }
            }
    }

    companion object {
        private val tempDirectory = Files.createTempDirectory("spring-admin-edit-tests")
        private val databaseFile = tempDirectory.resolve("app.sqlite3")

        @JvmStatic
        @DynamicPropertySource
        fun registerProperties(registry: DynamicPropertyRegistry) {
            registry.add("spring.datasource.url") {
                "jdbc:sqlite:${databaseFile.toAbsolutePath()}?foreign_keys=on"
            }
        }
    }
}

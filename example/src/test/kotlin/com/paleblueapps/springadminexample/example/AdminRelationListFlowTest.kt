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
            .get("/admin/user/1/rel/posts")
            .andExpect {
                status { isOk() }
                content { string(Matchers.containsString("name=\"action\"")) }
                content { string(Matchers.containsString("Delete selected")) }
                content { string(Matchers.containsString("class=\"row-selector")) }
            }
    }

    @Test
    fun `detail page shows entities linking back without a mapped collection`() {
        val content =
            mockMvc
                .get("/admin/user/1")
                .andExpect {
                    status { isOk() }
                    content { string(Matchers.containsString("/admin/user/1/rel/userRole.user")) }
                    content { string(Matchers.containsString("· user")) }
                    // linked table shows the other side of the join (role), linked to its page
                    content { string(Matchers.containsString("href=\"/admin/role/1\"")) }
                    // Post.user is already shown via User.posts (mappedBy), so no duplicate
                    content { string(Matchers.not(Matchers.containsString("/rel/post.user"))) }
                }.andReturn()
                .response
                .contentAsString

        assertTrue(content.contains("/admin/user/1/rel/posts"))
    }

    @Test
    fun `inverse relation opens in the relation list`() {
        mockMvc
            .get("/admin/role/3/rel/userRole.role")
            .andExpect {
                status { isOk() }
                content { string(Matchers.containsString("/admin/userRole/2")) }
                content { string(Matchers.not(Matchers.containsString("/admin/userRole/3\""))) }
            }
    }

    @Test
    fun `relation list sorts inherited LocalDateTime values descending`() {
        val content =
            mockMvc
                .get("/admin/board/1/rel/entries") {
                    param("sort", "createdAt")
                    param("dir", "desc")
                }.andExpect {
                    status { isOk() }
                    content { string(Matchers.containsString("newest")) }
                    content { string(Matchers.containsString("middle")) }
                    content { string(Matchers.containsString("older")) }
                    content { string(Matchers.containsString("2026-01-26T08:15")) }
                }.andReturn()
                .response
                .contentAsString

        val tableBody = content.substringAfter("<tbody class=\"divide-y divide-gray-100\">")

        assertTrue(tableBody.indexOf(">newest</span") < tableBody.indexOf(">middle</span"))
        assertTrue(tableBody.indexOf(">middle</span") < tableBody.indexOf(">older</span"))
    }

    @Test
    fun `relation list selected items can flow to existing delete confirmation`() {
        mockMvc
            .post("/admin/post/actions") {
                param("action", "delete")
                param("selectedIds", "1", "2")
            }.andExpect {
                status { is3xxRedirection() }
                redirectedUrl("/admin/post/delete")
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
                "jdbc:sqlite:${databaseFile.toAbsolutePath()}?foreign_keys=on"
            }
        }
    }
}

package com.paleblueapps.springadminexample.example

import org.hamcrest.Matchers.containsString
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.http.MediaType
import org.springframework.mock.web.MockHttpSession
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken
import org.springframework.security.core.authority.SimpleGrantedAuthority
import org.springframework.security.core.context.SecurityContextImpl
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.springframework.test.context.jdbc.Sql
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.post
import java.nio.file.Files

// The admin's own login (application.yaml: admin / admin), without the tests' usual signed-in admin
@SpringBootTest(properties = ["test.signed-in-admin=false"])
@AutoConfigureMockMvc
@Sql(scripts = ["/data.sql"], executionPhase = Sql.ExecutionPhase.BEFORE_TEST_METHOD)
class AdminSecurityTest(
    @param:Autowired private val mockMvc: MockMvc,
) {
    @Test
    fun `a visitor is sent to the login page`() {
        mockMvc.get("/admin/order").andExpect {
            status { is3xxRedirection() }
            redirectedUrl("/admin/login")
        }
        mockMvc.get("/admin/_autocomplete/customer").andExpect { status { is3xxRedirection() } }
    }

    @Test
    fun `the app's own pages keep Spring Boot's default security`() {
        mockMvc.get("/account").andExpect { status { isUnauthorized() } }
    }

    @Test
    fun `anyone can load the admin's logo`() {
        mockMvc.get("/brightcart-logo.svg").andExpect { status { isOk() } }
    }

    @Test
    fun `the login page shows a form with its CSRF token`() {
        mockMvc.get("/admin/login").andExpect {
            status { isOk() }
            content { string(containsString("name=\"username\"")) }
            content { string(containsString("name=\"password\"")) }
            content { string(containsString("name=\"_csrf\"")) }
        }
    }

    @Test
    fun `the right password logs in, a wrong one says so`() {
        mockMvc
            .post("/admin/login") {
                param("username", "admin")
                param("password", "admin")
                with(csrf())
            }.andExpect { redirectedUrl("/admin") }
        mockMvc
            .post("/admin/login") {
                param("username", "admin")
                param("password", "nope")
                with(csrf())
            }.andExpect { redirectedUrl("/admin/login?error") }
        mockMvc.get("/admin/login") { param("error", "") }.andExpect {
            content { string(containsString("Please enter the correct username and password")) }
        }
    }

    @Test
    fun `the app's other users can't use the admin`() {
        mockMvc.get("/admin/order") { with(user("someone").roles("USER")) }.andExpect { status { isForbidden() } }
    }

    @Test
    fun `the app's login and the admin's are kept apart`() {
        // Signed in to the app as one of its own admins: not signed in to the admin
        val appLogin =
            SecurityContextImpl(
                UsernamePasswordAuthenticationToken.authenticated("staff", null, listOf(SimpleGrantedAuthority("ROLE_ADMIN"))),
            )
        val appSession = MockHttpSession().apply { setAttribute("SPRING_SECURITY_CONTEXT", appLogin) }
        mockMvc.get("/admin/order") { session = appSession }.andExpect { redirectedUrl("/admin/login") }

        // Signed in to the admin: not signed in to the app
        val adminSession = MockHttpSession()
        mockMvc
            .post("/admin/login") {
                session = adminSession
                param("username", "admin")
                param("password", "admin")
                with(csrf())
            }.andExpect { redirectedUrl("/admin") }
        mockMvc.get("/admin/order") { session = adminSession }.andExpect { status { isOk() } }
        mockMvc.get("/account") { session = adminSession }.andExpect { status { isUnauthorized() } }
    }

    @Test
    fun `logging in to the admin returns to the admin, not to an app page`() {
        val session = MockHttpSession()
        // The app's login remembers this page to come back to
        mockMvc
            .get("/account") {
                this.session = session
                accept = MediaType.TEXT_HTML
            }.andExpect { redirectedUrl("/login") }
        mockMvc
            .post("/admin/login") {
                this.session = session
                param("username", "admin")
                param("password", "admin")
                with(csrf())
            }.andExpect { redirectedUrl("/admin") }
    }

    @Test
    fun `a change from another site is refused`() {
        // No CSRF token: what a form on another site would send with the admin's session
        mockMvc
            .post("/admin/customer/actions") {
                with(user("admin").roles("ADMIN"))
                param("action", "delete")
                param("selectAllMatching", "true")
            }.andExpect { status { isForbidden() } }
    }

    @Test
    fun `the header shows who's logged in and a way out`() {
        mockMvc.get("/admin") { with(user("admin").roles("ADMIN")) }.andExpect {
            status { isOk() }
            content { string(containsString("action=\"/admin/logout\"")) }
            content { string(containsString(">Log out</button>")) }
        }
        mockMvc
            .post("/admin/logout") {
                with(user("admin").roles("ADMIN"))
                with(csrf())
            }.andExpect { redirectedUrl("/admin/login?logout") }
    }

    companion object {
        private val tempDirectory = Files.createTempDirectory("spring-admin-security-tests")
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

package com.paleblueapps.springadminexample.example

import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.context.TestConfiguration
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.context.annotation.Bean
import org.springframework.http.MediaType
import org.springframework.mock.web.MockHttpSession
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf
import org.springframework.session.MapSessionRepository
import org.springframework.session.Session
import org.springframework.session.config.annotation.web.http.EnableSpringHttpSession
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.springframework.test.context.TestPropertySource
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.post
import java.nio.file.Files
import java.util.concurrent.ConcurrentHashMap
import kotlin.test.assertEquals
import kotlin.test.assertTrue

// An app that stores its sessions with Spring Session, as one keeping them in its database does
@SpringBootTest(properties = ["test.signed-in-admin=false"])
@AutoConfigureMockMvc
class AdminInMemorySessionTest(
    @param:Autowired private val mockMvc: MockMvc,
    @param:Autowired private val appSessions: AppSessions,
) {
    @BeforeEach
    fun clear() = appSessions.clear()

    private fun logIn(session: MockHttpSession) =
        mockMvc.post("/admin/login") {
            this.session = session
            param("username", "admin")
            param("password", "admin")
            with(csrf())
        }

    @Test
    fun `the admin's login stays out of the app's sessions and has its own timeout`() {
        val session = MockHttpSession()
        mockMvc.get("/admin/login") { this.session = session }.andExpect { status { isOk() } }
        logIn(session).andExpect { redirectedUrl("/admin") }
        for (page in listOf("/admin", "/admin/order", "/admin/order/new")) {
            mockMvc.get(page) { this.session = session }.andExpect { status { isOk() } }
        }

        assertEquals(30 * 60, session.maxInactiveInterval)
        assertTrue(appSessions.isEmpty(), "the admin used the app's sessions: $appSessions")
    }

    @Test
    fun `the app's own pages still use the app's sessions`() {
        // Its login remembers the page to come back to
        mockMvc.get("/account") { accept = MediaType.TEXT_HTML }.andExpect { redirectedUrl("/login") }
        assertEquals(1, appSessions.size)
    }

    @Nested
    @TestPropertySource(properties = ["spring.data.admin.security.session.in-memory=false"])
    inner class TurnedOff {
        @Test
        fun `the admin uses the app's sessions`() {
            appSessions.clear()
            logIn(MockHttpSession()).andExpect { redirectedUrl("/admin") }
            assertEquals(1, appSessions.size)
        }
    }

    @Nested
    @TestPropertySource(properties = ["server.servlet.session.cookie.name=APP"])
    inner class SharedCookieName {
        @Test
        fun `the admin uses the app's sessions`() {
            appSessions.clear()
            logIn(MockHttpSession()).andExpect { redirectedUrl("/admin") }
            assertEquals(1, appSessions.size)
        }
    }

    class AppSessions : ConcurrentHashMap<String, Session>()

    @TestConfiguration
    @EnableSpringHttpSession
    class Config {
        @Bean
        fun appSessions() = AppSessions()

        @Bean
        fun sessionRepository(appSessions: AppSessions) = MapSessionRepository(appSessions)
    }

    companion object {
        private val databaseFile = Files.createTempDirectory("spring-admin-session-tests").resolve("app.sqlite3")

        @JvmStatic
        @DynamicPropertySource
        fun registerProperties(registry: DynamicPropertyRegistry) {
            registry.add("spring.datasource.url") {
                "jdbc:sqlite:${databaseFile.toAbsolutePath()}?foreign_keys=on&date_class=TEXT"
            }
        }
    }
}

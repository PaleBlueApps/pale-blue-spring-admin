package com.paleblueapps.springadminexample.example

import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.mock.web.MockHttpSession
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.springframework.test.context.TestPropertySource
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.post
import java.nio.file.Files
import kotlin.test.assertEquals
import kotlin.test.assertFalse

// An app without Spring Session: its login and the admin's share the server's session
@SpringBootTest(properties = ["test.signed-in-admin=false", "spring.data.admin.security.session.timeout=3s"])
@AutoConfigureMockMvc
class AdminLoginTimeoutTest(
    @param:Autowired private val mockMvc: MockMvc,
) {
    private val session = MockHttpSession().apply { maxInactiveInterval = 36_000 }

    private fun logIn() =
        mockMvc
            .post("/admin/login") {
                session = this@AdminLoginTimeoutTest.session
                param("username", "admin")
                param("password", "admin")
                with(csrf())
            }

    private fun open(url: String) = mockMvc.get(url) { session = this@AdminLoginTimeoutTest.session }

    @Test
    fun `an unused admin login ends, and the app's session goes on`() {
        logIn().andExpect { redirectedUrl("/admin") }
        Thread.sleep(2_000)
        open("/admin/order").andExpect { status { isOk() } }
        // The app's pages may show the admin's logo, which isn't using the admin
        Thread.sleep(2_000)
        open("/brightcart-logo.svg").andExpect { status { isOk() } }
        Thread.sleep(2_000)
        open("/admin/order").andExpect { redirectedUrl("/admin/login") }

        assertFalse(session.isInvalid)
        assertEquals(36_000, session.maxInactiveInterval)

        // Back to the page that asked for the login
        logIn().andExpect { redirectedUrl("http://localhost/admin/order?continue") }
        open("/admin/order").andExpect { status { isOk() } }
    }

    @Nested
    @TestPropertySource(properties = ["spring.data.admin.security.session.in-memory=false"])
    inner class TurnedOff {
        @Test
        fun `the login lasts as long as the app's session`() {
            logIn()
            Thread.sleep(3_500)
            open("/admin/order").andExpect { status { isOk() } }
        }
    }

    companion object {
        private val databaseFile = Files.createTempDirectory("spring-admin-timeout-tests").resolve("app.sqlite3")

        @JvmStatic
        @DynamicPropertySource
        fun registerProperties(registry: DynamicPropertyRegistry) {
            registry.add("spring.datasource.url") {
                "jdbc:sqlite:${databaseFile.toAbsolutePath()}?foreign_keys=on&date_class=TEXT"
            }
        }
    }
}

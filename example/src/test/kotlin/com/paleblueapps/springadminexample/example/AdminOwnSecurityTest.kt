package com.paleblueapps.springadminexample.example

import org.hamcrest.Matchers.containsString
import org.hamcrest.Matchers.not
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.get
import java.nio.file.Files

// An app that secures the admin itself: the admin's own login stays out of the way
@SpringBootTest(properties = ["spring.data.admin.security.enabled=false"])
@AutoConfigureMockMvc
class AdminOwnSecurityTest(
    @param:Autowired private val mockMvc: MockMvc,
) {
    @Test
    fun `the header names the user but leaves logging out to the app`() {
        mockMvc.get("/admin").andExpect {
            status { isOk() }
            content { string(containsString(">admin</span>")) }
            content { string(not(containsString(">Log out</button>"))) }
        }
    }

    companion object {
        private val tempDirectory = Files.createTempDirectory("spring-admin-own-security-tests")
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

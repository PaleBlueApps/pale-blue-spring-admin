package com.paleblueapps.springadminexample.example

import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Value
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import java.net.CookieManager
import java.net.URI
import java.net.URLEncoder
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.file.Files
import kotlin.test.assertEquals

// A real server: error pages are a second dispatch, which MockMvc doesn't make
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = ["test.signed-in-admin=false"])
class AdminErrorPageTest(
    @param:Value("\${local.server.port}") private val port: Int,
) {
    private val client = HttpClient.newBuilder().cookieHandler(CookieManager()).build()

    private fun send(
        path: String,
        form: Map<String, String>? = null,
    ): HttpResponse<String> {
        val request = HttpRequest.newBuilder(URI("http://localhost:$port$path")).header("Accept", "text/html")
        if (form != null) {
            val body = form.entries.joinToString("&") { (k, v) -> "$k=${URLEncoder.encode(v, Charsets.UTF_8)}" }
            request.header("Content-Type", "application/x-www-form-urlencoded").POST(HttpRequest.BodyPublishers.ofString(body))
        }
        return client.send(request.build(), HttpResponse.BodyHandlers.ofString())
    }

    private fun csrf() = Regex("name=\"_csrf\" value=\"([^\"]+)\"").find(send("/admin/login").body())!!.groupValues[1]

    @Test
    fun `a logged-in admin sees the error page, not the app's login`() {
        // A stale token on the login form
        assertEquals(403, send("/admin/login", mapOf("username" to "admin", "password" to "admin", "_csrf" to "stale")).statusCode())

        val login = send("/admin/login", mapOf("username" to "admin", "password" to "admin", "_csrf" to csrf()))
        assertEquals(
            "/admin",
            login
                .headers()
                .firstValue("Location")
                .orElse(null)
                ?.let { URI(it).path },
        )
        assertEquals(404, send("/admin/customer/99999").statusCode())
        assertEquals(404, send("/admin/order_item").statusCode())
    }

    companion object {
        private val databaseFile = Files.createTempDirectory("spring-admin-error-tests").resolve("app.sqlite3")

        @JvmStatic
        @DynamicPropertySource
        fun registerProperties(registry: DynamicPropertyRegistry) {
            registry.add("spring.datasource.url") { "jdbc:sqlite:${databaseFile.toAbsolutePath()}?foreign_keys=on&date_class=TEXT" }
        }
    }
}

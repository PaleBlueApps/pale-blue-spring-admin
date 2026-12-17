package com.paleblueapps.springadminexample.example

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.springframework.boot.builder.SpringApplicationBuilder
import org.springframework.boot.web.servlet.FilterRegistrationBean
import org.springframework.context.ConfigurableApplicationContext
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.session.MapSessionRepository
import org.springframework.session.config.annotation.web.http.EnableSpringHttpSession
import org.springframework.session.web.http.DefaultCookieSerializer
import java.net.CookieManager
import java.net.URI
import java.net.URLEncoder
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse.BodyHandlers
import java.nio.file.Files
import java.util.concurrent.ConcurrentHashMap
import kotlin.test.assertContains
import kotlin.test.assertEquals

// Over a real server: MockMvc has no cookies of its own and never sends a page early
class AdminSessionServerTest {
    @Configuration
    @EnableSpringHttpSession
    class StoredSessions {
        @Bean
        fun sessionRepository() = MapSessionRepository(ConcurrentHashMap())

        @Bean
        fun cookieSerializer() = DefaultCookieSerializer().apply { setCookiePath("/") }
    }

    private fun start(
        vararg properties: String,
        storedSessions: Boolean = true,
    ): ConfigurableApplicationContext {
        val database = Files.createTempDirectory("spring-admin-server-tests").resolve("app.sqlite3")
        val defaults = listOf("server.port=0", "spring.datasource.url=jdbc:sqlite:$database?foreign_keys=on&date_class=TEXT")
        return SpringApplicationBuilder(ExampleApplication::class.java)
            .apply { if (storedSessions) sources(StoredSessions::class.java) }
            .run(*(defaults + properties).map { "--$it" }.toTypedArray())
    }

    /** Opens the login page first thing, logs in, follows a link, and returns the name of the cookie that carries the login. */
    private fun logIn(app: ConfigurableApplicationContext): String {
        val contextPath = app.environment.getProperty("server.servlet.context-path", "")
        val url = "http://localhost:${app.environment.getProperty("local.server.port")}$contextPath"
        val cookies = CookieManager()
        val browser = HttpClient.newBuilder().cookieHandler(cookies).build()

        val page = browser.send(HttpRequest.newBuilder(URI("$url/admin/login")).build(), BodyHandlers.ofString()).body()
        val token = Regex("name=\"_csrf\"[^>]*value=\"([^\"]*)\"").find(page)!!.groupValues[1]
        val form = "username=admin&password=admin&_csrf=${URLEncoder.encode(token, Charsets.UTF_8)}"
        val login =
            HttpRequest
                .newBuilder(URI("$url/admin/login"))
                .header("Content-Type", "application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString(form))
                .build()
        assertEquals(302, browser.send(login, BodyHandlers.discarding()).statusCode())
        val home = browser.send(HttpRequest.newBuilder(URI("$url/admin")).build(), BodyHandlers.ofString()).body()
        val link = Regex("href=\"([^\"]*/order)\"").find(home)!!.groupValues[1]
        val list = browser.send(HttpRequest.newBuilder(URI(url).resolve(link)).build(), BodyHandlers.discarding())
        assertEquals(200, list.statusCode())
        return cookies.cookieStore.cookies
            .single()
            .name
    }

    @Test
    fun `the admin's login has the server's own cookie`() = start().use { assertEquals("JSESSIONID", logIn(it)) }

    @Test
    fun `so it does under a context path that the cookie is limited to`() =
        start("server.servlet.context-path=/shop", "server.servlet.session.cookie.path=/shop").use { assertEquals("JSESSIONID", logIn(it)) }

    @Test
    fun `opening the login page directly works with the app's sessions too`() =
        start("spring.data.admin.security.session.in-memory=false").use { assertEquals("SESSION", logIn(it)) }

    @Test
    fun `a server cookie that wouldn't reach the admin isn't used`() =
        start("server.servlet.session.cookie.path=/adm").use { assertEquals("SESSION", logIn(it)) }

    @Test
    fun `Spring Session on the classpath but unused leaves the app's session timeout alone`() =
        start(storedSessions = false).use {
            assertEquals("JSESSIONID", logIn(it))
            val filter = it.getBean("adminInMemorySessionFilter", FilterRegistrationBean::class.java)
            assertEquals(false, filter.isEnabled)
        }

    @Test
    fun `a base path can end in a slash`() = start("spring.data.admin.base-path=/admin/").use { assertEquals("JSESSIONID", logIn(it)) }

    @Test
    fun `the login can't take over the whole site`() {
        val error = assertThrows<Exception> { start("spring.data.admin.base-path=/").close() }
        assertContains(
            generateSequence<Throwable>(error) { it.cause }.last().message.orEmpty(),
            "base-path of its own, such as /admin",
        )
    }
}

package com.paleblueapps.springadminexample.example

import jakarta.persistence.EntityManagerFactory
import org.hibernate.SessionFactory
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.springframework.test.context.jdbc.Sql
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.get
import java.nio.file.Files
import kotlin.test.assertTrue

@SpringBootTest
@AutoConfigureMockMvc
@Sql(scripts = ["/data.sql"], executionPhase = Sql.ExecutionPhase.BEFORE_TEST_METHOD)
class AdminQueryCountTest(
    @param:Autowired private val mockMvc: MockMvc,
    @param:Autowired private val entityManagerFactory: EntityManagerFactory,
) {
    private fun queries(
        url: String,
        selectedIds: List<String>? = null,
    ): Long {
        val stats = entityManagerFactory.unwrap(SessionFactory::class.java).statistics
        stats.clear()
        mockMvc.get(url) { selectedIds?.let { flashAttr("selectedIds", it) } }.andExpect { status { isOk() } }
        return stats.prepareStatementCount
    }

    @Test
    fun `a list page loads its rows' linked records together, not one query per row`() {
        // 22 orders, each showing its customer and address: the page, the count, one load per linked type
        val count = queries("/admin/order")
        assertTrue(count <= 4, "expected at most 4 queries, ran $count")
    }

    @Test
    fun `a linked records list doesn't load the whole collection`() {
        // Olivia's orders: the parent, the page and the count
        val count = queries("/admin/customer/1/rel/orders")
        assertTrue(count <= 5, "expected at most 5 queries, ran $count")
    }

    @Test
    fun `confirming a bulk delete loads the records together`() {
        // All 22 orders, as "select all" sends them
        val count = queries("/admin/order/delete", (1..22).map(Int::toString))
        assertTrue(count <= 3, "expected at most 3 queries, ran $count")
    }

    companion object {
        private val tempDirectory = Files.createTempDirectory("spring-admin-query-tests")
        private val databaseFile = tempDirectory.resolve("app.sqlite3")

        @JvmStatic
        @DynamicPropertySource
        fun registerProperties(registry: DynamicPropertyRegistry) {
            registry.add("spring.datasource.url") {
                "jdbc:sqlite:${databaseFile.toAbsolutePath()}?foreign_keys=on&date_class=TEXT"
            }
            registry.add("spring.jpa.properties.hibernate.generate_statistics") { "true" }
        }
    }
}

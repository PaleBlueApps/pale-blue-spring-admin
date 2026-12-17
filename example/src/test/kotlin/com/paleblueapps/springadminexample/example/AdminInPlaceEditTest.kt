package com.paleblueapps.springadminexample.example

import jakarta.persistence.CascadeType
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.GeneratedValue
import jakarta.persistence.GenerationType
import jakarta.persistence.Id
import jakarta.persistence.ManyToOne
import jakarta.persistence.OneToMany
import jakarta.persistence.Version
import jakarta.validation.constraints.NotBlank
import org.hamcrest.Matchers
import org.hibernate.annotations.JdbcTypeCode
import org.hibernate.type.SqlTypes
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.post
import java.math.BigInteger
import java.nio.file.Files
import kotlin.test.assertEquals

// An entity the admin can't rebuild from its form: JSON columns, a type it can't read, and an id and children outside the constructor
@Entity
class Shop(
    @field:NotBlank
    @Column(nullable = false)
    var name: String,
    val code: String,
    var seats: Int? = null,
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(nullable = false)
    var templates: Map<String, String> = emptyMap(),
    @JdbcTypeCode(SqlTypes.JSON)
    var muted: Set<String>? = null,
    var capital: BigInteger = BigInteger.TEN,
    @get:NotBlank
    var city: String = "",
) {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    var id: Int? = null

    @Version
    var version: Int = 0

    var note: String = ""

    @OneToMany(mappedBy = "shop", cascade = [CascadeType.ALL], orphanRemoval = true)
    var shifts: MutableList<Shift> = mutableListOf()
}

@Entity
class Shift(
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    var id: Int? = null,
    @ManyToOne
    var shop: Shop,
)

@SpringBootTest
@AutoConfigureMockMvc
class AdminInPlaceEditTest(
    @param:Autowired private val mockMvc: MockMvc,
    @param:Autowired private val jdbc: JdbcTemplate,
) {
    @BeforeEach
    fun seed() {
        jdbc.update("delete from shift")
        jdbc.update("delete from shop")
        jdbc.update(
            "insert into shop (id, name, code, seats, templates, muted, capital, version, note, city) " +
                "values (1, 'Old', 'A', 4, '{\"hi\":\"Hello\"}', '[\"a\"]', 500, 3, 'n', 'Athens')",
        )
        jdbc.update("insert into shift (id, shop_id) values (1, 1)")
    }

    @Test
    fun `save changes the posted fields and keeps everything else`() {
        save("name" to "New", "code" to "B", "seats" to "", "note" to "changed", "version" to "3", "capital" to "tampered")
            .andExpect { flash { attributeExists("message") } }

        val row = jdbc.queryForList("select * from shop").single()
        assertEquals(1, row["id"])
        assertEquals("New", row["name"])
        assertEquals("B", row["code"])
        assertEquals(null, row["seats"])
        assertEquals("changed", row["note"])
        assertEquals("{\"hi\":\"Hello\"}", row["templates"])
        assertEquals("500", row["capital"].toString())
        assertEquals(1, jdbc.queryForObject("select count(*) from shift", Int::class.java))
    }

    @Test
    fun `a save from an outdated form is refused`() {
        save("name" to "New", "version" to "2")
            .andExpect { flash { attribute("error", Matchers.containsString("changed since")) } }

        assertEquals("Old", jdbc.queryForObject("select name from shop", String::class.java))
    }

    @Test
    fun `a field the admin cannot convert is read-only, and a new record gets its default`() {
        mockMvc.get("/admin/shop/1").andExpect {
            content { string(Matchers.matchesRegex("(?s).*<input[^>]*name=\"capital\"[^>]*readonly.*")) }
        }
        mockMvc
            .post("/admin/shop") {
                param("name", "Second")
                param("code", "C")
                param("city", "Patras")
                param("templates", "")
            }.andExpect { flash { attributeExists("message") } }

        assertEquals("{}", jdbc.queryForObject("select templates from shop where name = 'Second'", String::class.java))
    }

    @Test
    fun `a JSON field is shown and saved as JSON`() {
        mockMvc.get("/admin/shop/1").andExpect {
            content { string(Matchers.containsString("{&quot;hi&quot;:&quot;Hello&quot;}</textarea>")) }
        }

        save("templates" to "{\"hi\": \"Γεια\", \"bye\": \"Bye\"}", "muted" to "[\"b\"]")
            .andExpect { flash { attributeExists("message") } }
        assertEquals("{\"hi\":\"Γεια\",\"bye\":\"Bye\"}", stored("templates"))
        assertEquals("[\"b\"]", stored("muted"))

        save("muted" to "").andExpect { flash { attributeExists("message") } }
        assertEquals(null, stored("muted"))
    }

    @Test
    fun `JSON that doesn't fit the field is refused`() {
        for (bad in listOf("{hi=Hello}", "[\"a\"]", "{\"hi\": null}", "null", "")) {
            save("name" to "New", "templates" to bad)
                .andExpect { flash { attribute("error", Matchers.startsWith("templates ")) } }
        }
        assertEquals("{\"hi\":\"Hello\"}", stored("templates"))
        assertEquals("Old", stored("name"))
    }

    @Test
    fun `a NotBlank text is required, on the field or its getter`() {
        mockMvc.get("/admin/shop/1").andExpect {
            for (name in listOf("name", "city")) {
                content { string(Matchers.matchesRegex("(?s).*<input[^>]*name=\"$name\"[^>]*required.*")) }
            }
            content { string(Matchers.not(Matchers.matchesRegex("(?s).*<input[^>]*name=\"code\"[^>]*required.*"))) }
        }
        for (blank in listOf("", "  ")) {
            save("name" to blank).andExpect { flash { attribute("error", "name is required.") } }
            save("city" to blank).andExpect { flash { attribute("error", "city is required.") } }
            // Not even when the constructor has a default for it
            mockMvc
                .post("/admin/shop") {
                    param("name", "Second")
                    param("code", "C")
                    param("city", blank)
                }.andExpect { flash { attribute("error", "city is required.") } }
        }
        assertEquals("Old", stored("name"))
        assertEquals("Athens", stored("city"))
        save("code" to "").andExpect { flash { attributeExists("message") } }
    }

    private fun stored(column: String): String? = jdbc.queryForObject("select $column from shop where id = 1", String::class.java)

    private fun save(vararg fields: Pair<String, String>) =
        mockMvc.post("/admin/shop/1") { fields.forEach { (name, value) -> param(name, value) } }

    companion object {
        @JvmStatic
        @DynamicPropertySource
        fun properties(registry: DynamicPropertyRegistry) {
            val db = Files.createTempFile("admin-in-place", ".sqlite3")
            registry.add("spring.datasource.url") { "jdbc:sqlite:$db?foreign_keys=on&date_class=TEXT" }
        }
    }
}

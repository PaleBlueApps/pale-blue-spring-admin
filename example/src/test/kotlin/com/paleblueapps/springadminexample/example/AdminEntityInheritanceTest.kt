package com.paleblueapps.springadminexample.example

import com.paleblueapps.springadmin.core.AdminEntityRegistry
import jakarta.persistence.Entity
import jakarta.persistence.GeneratedValue
import jakarta.persistence.GenerationType
import jakarta.persistence.Id
import jakarta.persistence.Inheritance
import jakarta.persistence.InheritanceType
import jakarta.persistence.ManyToOne
import org.hamcrest.Matchers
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
import java.nio.file.Files
import kotlin.test.assertEquals

// An entity with a subclass entity of its own, and a record linking to the parent class
@Entity
@Inheritance(strategy = InheritanceType.SINGLE_TABLE)
open class Vehicle(
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    open var id: Int? = null,
    open var plate: String = "",
) {
    override fun toString(): String = "Vehicle $plate"
}

@Entity
class Car(
    id: Int? = null,
    plate: String = "",
    var doors: Int = 4,
) : Vehicle(id, plate)

@Entity
class Trip(
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    var id: Int? = null,
    @ManyToOne
    var vehicle: Vehicle,
    var note: String = "",
)

@SpringBootTest
@AutoConfigureMockMvc
class AdminEntityInheritanceTest(
    @param:Autowired private val mockMvc: MockMvc,
    @param:Autowired private val registry: AdminEntityRegistry,
    @param:Autowired private val jdbc: JdbcTemplate,
) {
    @BeforeEach
    fun seed() {
        jdbc.update("delete from trip")
        jdbc.update("delete from vehicle")
        jdbc.update("insert into vehicle (dtype, id, plate) values ('Vehicle', 1, 'AAA-111')")
        jdbc.update("insert into vehicle (dtype, id, plate, doors) values ('Car', 2, 'BBB-222', 5)")
        jdbc.update("insert into trip (id, vehicle_id, note) values (1, 1, 'to town')")
        jdbc.update("insert into trip (id, vehicle_id, note) values (2, 2, 'to the coast')")
    }

    @Test
    fun `an entity with a subclass entity resolves to itself`() {
        assertEquals("vehicle", registry.getByJavaType(Vehicle::class.java)?.entityName)
        assertEquals("car", registry.getByJavaType(Car::class.java)?.entityName)
    }

    @Test
    fun `a linked record links to its own entity, not a parent or child of it`() {
        mockMvc
            .get("/admin/trip")
            .andExpect {
                status { isOk() }
                content { string(Matchers.containsString("href=\"/admin/vehicle/1\"")) }
                content { string(Matchers.containsString("href=\"/admin/car/2\"")) }
            }
    }

    @Test
    fun `the form looks for linked records in their own entity`() {
        mockMvc
            .get("/admin/trip/1")
            .andExpect {
                status { isOk() }
                content { string(Matchers.containsString("_autocomplete/vehicle")) }
                content { string(Matchers.not(Matchers.containsString("_autocomplete/car"))) }
            }
    }

    companion object {
        private val tempDirectory = Files.createTempDirectory("spring-admin-inheritance-tests")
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

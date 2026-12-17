package com.paleblueapps.springadminexample.example.entity

import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.ForeignKey
import jakarta.persistence.GeneratedValue
import jakarta.persistence.GenerationType
import jakarta.persistence.Id
import jakarta.persistence.JoinColumn
import jakarta.persistence.ManyToOne
import jakarta.persistence.Table
import org.hibernate.annotations.JdbcTypeCode
import org.hibernate.type.SqlTypes
import java.math.BigDecimal

@Entity
@Table(name = "products")
class Product(
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    var id: Int? = null,
    @Column(nullable = false, unique = true)
    var sku: String,
    @Column(nullable = false)
    var name: String,
    @Column(columnDefinition = "TEXT")
    var description: String? = null,
    @Column(nullable = false)
    var price: BigDecimal,
    @Column(nullable = false)
    var stockQuantity: Int,
    @Column(nullable = false)
    var active: Boolean = true,
    // Edited as JSON text in the admin
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(nullable = false)
    var specs: Map<String, String> = emptyMap(),
    @ManyToOne
    @JoinColumn(name = "category_id", nullable = false, foreignKey = ForeignKey(name = "fk_products_category"))
    var category: Category,
) {
    // Identity is the database id: stable across state changes and Hibernate proxies.
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is Product) return false
        return id != null && id == other.id
    }

    override fun hashCode(): Int = Product::class.hashCode()

    override fun toString(): String = name
}

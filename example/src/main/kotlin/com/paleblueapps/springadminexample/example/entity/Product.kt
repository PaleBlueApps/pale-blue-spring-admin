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
import java.math.BigDecimal

@Entity
@Table(name = "products")
class Product(
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    val id: Int? = null,
    @Column(nullable = false, unique = true)
    val sku: String,
    @Column(nullable = false)
    val name: String,
    @Column(columnDefinition = "TEXT")
    val description: String? = null,
    @Column(nullable = false)
    val price: BigDecimal,
    @Column(nullable = false)
    val stockQuantity: Int,
    @Column(nullable = false)
    val active: Boolean = true,
    @ManyToOne
    @JoinColumn(name = "category_id", nullable = false, foreignKey = ForeignKey(name = "fk_products_category"))
    val category: Category,
) {
    override fun toString(): String = name
}

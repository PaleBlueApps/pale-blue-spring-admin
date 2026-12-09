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
import jakarta.persistence.UniqueConstraint
import java.math.BigDecimal

@Entity
@Table(
    name = "order_items",
    uniqueConstraints = [UniqueConstraint(name = "uk_order_items_order_product", columnNames = ["order_id", "product_id"])],
)
class OrderItem(
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    val id: Int? = null,
    @ManyToOne
    @JoinColumn(name = "order_id", nullable = false, foreignKey = ForeignKey(name = "fk_order_items_order"))
    val order: Order,
    @ManyToOne
    @JoinColumn(name = "product_id", nullable = false, foreignKey = ForeignKey(name = "fk_order_items_product"))
    val product: Product,
    @Column(nullable = false)
    val quantity: Int,
    @Column(nullable = false)
    val unitPrice: BigDecimal,
) {
    override fun toString(): String = "$quantity × $product"
}

package com.paleblueapps.springadminexample.example.entity

import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.FetchType
import jakarta.persistence.ForeignKey
import jakarta.persistence.GeneratedValue
import jakarta.persistence.GenerationType
import jakarta.persistence.Id
import jakarta.persistence.JoinColumn
import jakarta.persistence.ManyToOne
import jakarta.persistence.OneToMany
import jakarta.persistence.Table
import java.time.LocalDateTime

// "Order" is a reserved word in JPQL, so the JPA entity name differs from the class name.
@Entity(name = "CustomerOrder")
@Table(name = "orders")
class Order(
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    val id: Int? = null,
    @Column(nullable = false, unique = true)
    val orderNumber: String,
    @ManyToOne
    @JoinColumn(name = "customer_id", nullable = false, foreignKey = ForeignKey(name = "fk_orders_customer"))
    val customer: Customer,
    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    val status: OrderStatus,
    @ManyToOne
    @JoinColumn(name = "shipping_address_id", foreignKey = ForeignKey(name = "fk_orders_address"))
    val shippingAddress: Address? = null,
    @OneToMany(mappedBy = "order", fetch = FetchType.LAZY)
    val items: List<OrderItem> = emptyList(),
    createdAt: LocalDateTime,
) : AuditedEntity(createdAt) {
    override fun toString(): String = orderNumber
}

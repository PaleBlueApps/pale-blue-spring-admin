package com.paleblueapps.springadminexample.example.entity

import com.paleblueapps.springadmin.annotation.AdminInline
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
    var id: Int? = null,
    @Column(nullable = false, unique = true)
    var orderNumber: String,
    @ManyToOne
    @JoinColumn(name = "customer_id", nullable = false, foreignKey = ForeignKey(name = "fk_orders_customer"))
    var customer: Customer,
    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    var status: OrderStatus,
    @ManyToOne
    @JoinColumn(name = "shipping_address_id", foreignKey = ForeignKey(name = "fk_orders_address"))
    var shippingAddress: Address? = null,
    // Order items are edited in the order's form
    @AdminInline
    @OneToMany(mappedBy = "order", fetch = FetchType.LAZY)
    var items: MutableList<OrderItem> = mutableListOf(),
    createdAt: LocalDateTime,
) : AuditedEntity(createdAt) {
    // Identity is the database id: stable across state changes and Hibernate proxies.
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is Order) return false
        return id != null && id == other.id
    }

    override fun hashCode(): Int = Order::class.hashCode()

    override fun toString(): String = orderNumber
}

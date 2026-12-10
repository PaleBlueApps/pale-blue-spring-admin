package com.paleblueapps.springadminexample.example.entity

import com.paleblueapps.springadmin.annotation.AdminComputedField
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.FetchType
import jakarta.persistence.GeneratedValue
import jakarta.persistence.GenerationType
import jakarta.persistence.Id
import jakarta.persistence.OneToMany
import jakarta.persistence.OrderBy
import jakarta.persistence.Table

@Entity
@Table(name = "customers")
class Customer(
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    var id: Int? = null,
    @Column(nullable = false)
    var firstName: String,
    @Column(nullable = false)
    var lastName: String,
    @Column(nullable = false, unique = true)
    var email: String,
    var phone: String? = null,
    @Column(nullable = false)
    var loyaltyPoints: Int = 0,
    // Mapped collection: shown on the customer page as "orders", newest first.
    // Addresses and reviews are not mapped here and show up as linked records instead.
    @OneToMany(mappedBy = "customer", fetch = FetchType.LAZY)
    @OrderBy("createdAt desc")
    var orders: MutableList<Order> = mutableListOf(),
) {
    // Identity is the database id: stable across state changes and Hibernate proxies.
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is Customer) return false
        return id != null && id == other.id
    }

    override fun hashCode(): Int = Customer::class.hashCode()

    override fun toString(): String = "$firstName $lastName"

    @AdminComputedField("Orders placed")
    fun getOrdersPlaced(): Int = orders.size
}

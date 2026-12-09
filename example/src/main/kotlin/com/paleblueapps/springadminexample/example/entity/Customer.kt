package com.paleblueapps.springadminexample.example.entity

import com.paleblueapps.springadmin.annotation.AdminComputedField
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.FetchType
import jakarta.persistence.GeneratedValue
import jakarta.persistence.GenerationType
import jakarta.persistence.Id
import jakarta.persistence.OneToMany
import jakarta.persistence.Table

@Entity
@Table(name = "customers")
class Customer(
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    val id: Int? = null,
    @Column(nullable = false)
    val firstName: String,
    @Column(nullable = false)
    val lastName: String,
    @Column(nullable = false, unique = true)
    val email: String,
    val phone: String? = null,
    @Column(nullable = false)
    val loyaltyPoints: Int = 0,
    // Mapped collection: shown on the customer page as "orders".
    // Addresses and reviews are not mapped here and show up as linked records instead.
    @OneToMany(mappedBy = "customer", fetch = FetchType.LAZY)
    val orders: List<Order> = emptyList(),
) {
    override fun toString(): String = "$firstName $lastName"

    @AdminComputedField("Orders placed")
    fun getOrdersPlaced(): Int = orders.size
}

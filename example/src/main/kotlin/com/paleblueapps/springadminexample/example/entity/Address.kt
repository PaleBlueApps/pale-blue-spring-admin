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

@Entity
@Table(name = "addresses")
class Address(
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    var id: Int? = null,
    @ManyToOne
    @JoinColumn(name = "customer_id", nullable = false, foreignKey = ForeignKey(name = "fk_addresses_customer"))
    var customer: Customer,
    @Column(nullable = false)
    var label: String,
    @Column(nullable = false)
    var line1: String,
    @Column(nullable = false)
    var city: String,
    @Column(nullable = false)
    var postalCode: String,
    @Column(nullable = false)
    var country: String,
) {
    // Identity is the database id: stable across state changes and Hibernate proxies.
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is Address) return false
        return id != null && id == other.id
    }

    override fun hashCode(): Int = Address::class.hashCode()

    override fun toString(): String = "$line1, $city"
}

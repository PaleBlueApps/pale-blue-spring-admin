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
    val id: Int? = null,
    @ManyToOne
    @JoinColumn(name = "customer_id", nullable = false, foreignKey = ForeignKey(name = "fk_addresses_customer"))
    val customer: Customer,
    @Column(nullable = false)
    val label: String,
    @Column(nullable = false)
    val line1: String,
    @Column(nullable = false)
    val city: String,
    @Column(nullable = false)
    val postalCode: String,
    @Column(nullable = false)
    val country: String,
) {
    override fun toString(): String = "$line1, $city"
}

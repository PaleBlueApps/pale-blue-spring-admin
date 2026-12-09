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
import java.time.LocalDateTime

@Entity
@Table(name = "reviews")
class Review(
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    val id: Int? = null,
    @ManyToOne
    @JoinColumn(name = "product_id", nullable = false, foreignKey = ForeignKey(name = "fk_reviews_product"))
    val product: Product,
    @ManyToOne
    @JoinColumn(name = "customer_id", nullable = false, foreignKey = ForeignKey(name = "fk_reviews_customer"))
    val customer: Customer,
    @Column(nullable = false)
    val rating: Int,
    @Column(nullable = false)
    val title: String,
    @Column(columnDefinition = "TEXT")
    val body: String? = null,
    createdAt: LocalDateTime,
) : AuditedEntity(createdAt) {
    override fun toString(): String = title
}

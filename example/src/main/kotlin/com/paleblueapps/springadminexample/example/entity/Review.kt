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
    var id: Int? = null,
    @ManyToOne
    @JoinColumn(name = "product_id", nullable = false, foreignKey = ForeignKey(name = "fk_reviews_product"))
    var product: Product,
    @ManyToOne
    @JoinColumn(name = "customer_id", nullable = false, foreignKey = ForeignKey(name = "fk_reviews_customer"))
    var customer: Customer,
    @Column(nullable = false)
    var rating: Int,
    @Column(nullable = false)
    var title: String,
    @Column(columnDefinition = "TEXT")
    var body: String? = null,
    createdAt: LocalDateTime,
) : AuditedEntity(createdAt) {
    // Identity is the database id: stable across state changes and Hibernate proxies.
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is Review) return false
        return id != null && id == other.id
    }

    override fun hashCode(): Int = Review::class.hashCode()

    override fun toString(): String = title
}

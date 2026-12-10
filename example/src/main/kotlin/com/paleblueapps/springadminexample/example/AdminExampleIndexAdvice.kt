package com.paleblueapps.springadminexample.example

import com.paleblueapps.springadmin.web.AdminIndexController
import com.paleblueapps.springadminexample.example.entity.Order
import com.paleblueapps.springadminexample.example.entity.OrderStatus
import com.paleblueapps.springadminexample.example.entity.Product
import jakarta.persistence.EntityManager
import org.springframework.web.bind.annotation.ControllerAdvice
import org.springframework.web.bind.annotation.ModelAttribute
import java.math.BigDecimal

// Example of custom index content: a small store overview shown above the entity list.
@ControllerAdvice(assignableTypes = [AdminIndexController::class])
class AdminExampleIndexAdvice(
    private val em: EntityManager,
) {
    data class StoreStats(
        val revenue: BigDecimal,
        val orders: Long,
        val toShip: Long,
        val customers: Long,
    )

    @ModelAttribute("storeStats")
    fun storeStats() =
        StoreStats(
            revenue =
                em
                    .createQuery(
                        "select coalesce(sum(i.quantity * i.unitPrice), 0) from OrderItem i where i.order.status <> :cancelled",
                        BigDecimal::class.java,
                    ).setParameter("cancelled", OrderStatus.CANCELLED)
                    .singleResult,
            orders = count("select count(o) from CustomerOrder o"),
            toShip =
                em
                    .createQuery("select count(o) from CustomerOrder o where o.status = :paid", Long::class.javaObjectType)
                    .setParameter("paid", OrderStatus.PAID)
                    .singleResult,
            customers = count("select count(c) from Customer c"),
        )

    @ModelAttribute("lowStockProducts")
    fun lowStockProducts(): List<Product> =
        em
            .createQuery(
                "select p from Product p join fetch p.category where p.active = true and p.stockQuantity < 20 order by p.stockQuantity",
                Product::class.java,
            ).setMaxResults(5)
            .resultList

    @ModelAttribute("recentOrders")
    fun recentOrders(): List<Order> =
        em
            .createQuery(
                "select o from CustomerOrder o join fetch o.customer left join fetch o.shippingAddress order by o.createdAt desc",
                Order::class.java,
            ).setMaxResults(5)
            .resultList

    private fun count(jpql: String): Long = em.createQuery(jpql, Long::class.javaObjectType).singleResult
}

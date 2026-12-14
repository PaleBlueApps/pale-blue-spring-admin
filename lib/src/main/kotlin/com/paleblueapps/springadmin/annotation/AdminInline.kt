package com.paleblueapps.springadmin.annotation

/**
 * Edit a `@OneToMany(mappedBy = ...)` collection's records inside its parent's form, like a Django
 * admin inline: `@AdminInline val items: MutableList<OrderItem>` puts an order items table on the
 * order form, saved with the order. [extra] blank rows are offered for new records.
 */
@Target(AnnotationTarget.FIELD)
@Retention(AnnotationRetention.RUNTIME)
annotation class AdminInline(
    val extra: Int = 1,
)

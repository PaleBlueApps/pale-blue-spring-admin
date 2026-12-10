package com.paleblueapps.springadmin.web

/** Turns field names into display labels, e.g. "orderNumber" -> "Order Number". Exposed to templates as `labels`. */
object AdminLabels {
    fun of(name: String): String =
        name
            .replace(Regex("([a-z])([A-Z])"), "$1 $2")
            .replace('_', ' ')
            .replaceFirstChar { it.uppercase() }
}

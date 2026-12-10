package com.paleblueapps.springadmin.autoconfigure

import org.springframework.boot.context.properties.ConfigurationProperties

@ConfigurationProperties(prefix = "spring.data.admin")
data class AdminProperties(
    val enabled: Boolean = true,
    val basePath: String = "/admin",
    val ui: Ui = Ui(),
    val pagination: Pagination = Pagination(),
    val security: Security = Security(),
) {
    init {
        require(basePath.isNotBlank()) { "basePath must not be blank" }
        require(basePath.startsWith("/")) { "basePath must start with /" }
    }

    data class Ui(
        val title: String = "Paleblue Spring Admin",
        val indexFragments: IndexFragments = IndexFragments(),
        // Shown in the header (and used as the favicon); null keeps the default mark.
        val logoUrl: String? = null,
    ) {
        data class IndexFragments(
            val beforeEntities: List<String> = emptyList(),
            val afterEntities: List<String> = emptyList(),
        )
    }

    // The admin's own login, used unless the app defines a SecurityFilterChain bean named adminSecurityFilterChain
    data class Security(
        // false: the app secures the admin itself (or leaves it open)
        val enabled: Boolean = true,
        val username: String? = null,
        // Plain text, or encoded with its id prefix, e.g. {bcrypt}$2a$10$...
        val password: String? = null,
        val role: String = "ADMIN",
    ) {
        // Kept out of logs
        override fun toString() = "Security(enabled=$enabled, username=$username, password=${password?.let { "******" }}, role=$role)"
    }

    data class Pagination(
        val defaultSize: Int = 25,
        val maxSize: Int = 200,
    )
}

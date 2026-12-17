package com.paleblueapps.springadmin.autoconfigure

import org.springframework.boot.context.properties.ConfigurationProperties
import java.time.Duration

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
        // The admin's links add their own slash, and Spring Security refuses a double one
        require(!basePath.endsWith("/")) { "basePath must be a path such as /admin, without a / at the end" }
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
        val loginLimit: LoginLimit = LoginLimit(),
        val session: Session = Session(),
    ) {
        // Kept out of logs
        override fun toString() =
            "Security(enabled=$enabled, username=$username, password=${password?.let { "******" }}, role=$role, " +
                "loginLimit=$loginLimit, session=$session)"

        data class Session(
            // false: the admin's login is stored with the app's sessions (in its database, Redis...) and lasts as long
            val inMemory: Boolean = true,
            // The admin's login ends after this long without using the admin
            val timeout: Duration = Duration.ofMinutes(30),
        ) {
            init {
                require(timeout.toSeconds() in 1..Int.MAX_VALUE) { "session.timeout must be at least a second" }
            }
        }

        // Locks a client (by IP) out of the login after too many failed attempts
        data class LoginLimit(
            val enabled: Boolean = true,
            val maxFailures: Int = 5,
            // Counted from the last failure, e.g. 15m
            val lockout: Duration = Duration.ofMinutes(15),
        ) {
            init {
                require(maxFailures >= 1) { "login-limit.max-failures must be at least 1" }
                require(lockout.isPositive) { "login-limit.lockout must be positive" }
            }
        }
    }

    data class Pagination(
        val defaultSize: Int = 25,
        val maxSize: Int = 200,
    )
}

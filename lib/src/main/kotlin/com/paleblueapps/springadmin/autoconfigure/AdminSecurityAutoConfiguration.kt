package com.paleblueapps.springadmin.autoconfigure

import jakarta.servlet.DispatcherType
import jakarta.servlet.Filter
import jakarta.servlet.RequestDispatcher
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import jakarta.servlet.http.HttpSession
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.ListableBeanFactory
import org.springframework.boot.autoconfigure.AutoConfiguration
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication
import org.springframework.boot.web.servlet.FilterRegistrationBean
import org.springframework.context.annotation.Bean
import org.springframework.core.Ordered
import org.springframework.core.annotation.Order
import org.springframework.core.env.Environment
import org.springframework.http.HttpMethod
import org.springframework.security.authentication.ProviderManager
import org.springframework.security.authentication.dao.DaoAuthenticationProvider
import org.springframework.security.config.annotation.web.builders.HttpSecurity
import org.springframework.security.core.userdetails.User
import org.springframework.security.provisioning.InMemoryUserDetailsManager
import org.springframework.security.web.SecurityFilterChain
import org.springframework.security.web.authentication.SavedRequestAwareAuthenticationSuccessHandler
import org.springframework.security.web.authentication.SimpleUrlAuthenticationFailureHandler
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter
import org.springframework.security.web.authentication.logout.LogoutFilter
import org.springframework.security.web.context.DelegatingSecurityContextRepository
import org.springframework.security.web.context.HttpSessionSecurityContextRepository
import org.springframework.security.web.context.RequestAttributeSecurityContextRepository
import org.springframework.security.web.context.SecurityContextHolderFilter
import org.springframework.security.web.savedrequest.HttpSessionRequestCache
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher.pathPattern
import org.springframework.security.web.util.matcher.OrRequestMatcher
import org.springframework.security.web.util.matcher.RequestMatcher
import org.springframework.util.ClassUtils
import java.time.Duration

/**
 * Logs in to the admin with the user from `spring.data.admin.security`, on the admin's own login page.
 * An app with its own `adminSecurityFilterChain` bean (SSO, its own users) replaces this.
 *
 * After Spring Boot's own web security, so an app relying on Boot's default chain keeps it for its other pages.
 */
@AutoConfiguration(
    afterName = [
        "org.springframework.boot.security.autoconfigure.web.servlet.ServletWebSecurityAutoConfiguration",
        "org.springframework.boot.security.autoconfigure.actuate.web.servlet.ManagementWebSecurityAutoConfiguration",
    ],
)
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
@ConditionalOnClass(SecurityFilterChain::class, HttpSecurity::class)
@ConditionalOnProperty(prefix = "spring.data.admin", name = ["enabled"], havingValue = "true", matchIfMissing = true)
@ConditionalOnProperty(prefix = "spring.data.admin.security", name = ["enabled"], havingValue = "true", matchIfMissing = true)
@ConditionalOnMissingBean(name = ["adminSecurityFilterChain"])
class AdminSecurityAutoConfiguration {
    /**
     * Keeps the admin's login in the server's memory when the app stores its sessions elsewhere, so that viewing
     * a page writes nothing to the app's database. Only with this login: an app's own may live in its sessions.
     */
    @Bean
    @ConditionalOnClass(name = [SPRING_SESSION_FILTER])
    @ConditionalOnProperty(prefix = "spring.data.admin.security.session", name = ["in-memory"], havingValue = "true", matchIfMissing = true)
    fun adminInMemorySessionFilter(
        props: AdminProperties,
        beans: ListableBeanFactory,
        environment: Environment,
    ): FilterRegistrationBean<Filter> {
        // On the classpath isn't enough: without its filter, the app's sessions are already the server's own.
        // Looked up here rather than with @ConditionalOnBean, as each kind of store has its own auto-configuration.
        val springSession = ClassUtils.forName(SPRING_SESSION_FILTER, beans.javaClass.classLoader)
        val isSpringSessionUsed = beans.getBeanNamesForType(springSession, true, false).isNotEmpty()
        val cookieProblem = if (isSpringSessionUsed) cookieProblem(props, environment) else null
        val timeoutSeconds =
            props.security.session.timeout
                .toSeconds()
                .toInt()
        val filter =
            Filter { request, response, chain ->
                // Spring Session leaves a request it has already seen to the server's own sessions
                request.setAttribute("$SPRING_SESSION_FILTER.FILTERED", true)
                try {
                    chain.doFilter(request, response)
                } finally {
                    // Nothing but the admin uses these, so one left by a visitor who never logs in goes too
                    (request as HttpServletRequest).getSession(false)?.maxInactiveInterval = timeoutSeconds
                }
            }
        return FilterRegistrationBean(filter)
            .apply {
                setName("adminInMemorySessionFilter")
                addUrlPatterns(props.basePath.trimEnd('/') + "/*")
                // Before Spring Session's
                order = Ordered.HIGHEST_PRECEDENCE
                isEnabled = isSpringSessionUsed && cookieProblem == null
            }.also {
                if (cookieProblem != null) {
                    LoggerFactory
                        .getLogger(AdminSecurityAutoConfiguration::class.java)
                        .warn("The admin's login is stored with the app's sessions, not in memory, because {}.", cookieProblem)
                }
            }
    }

    @Bean
    // Before the app's catch-all chains, which would otherwise claim the admin's pages
    @Order(Ordered.HIGHEST_PRECEDENCE + 10)
    fun adminSecurityFilterChain(
        http: HttpSecurity,
        props: AdminProperties,
    ): SecurityFilterChain {
        val base = props.basePath.trimEnd('/')
        check(base.isNotEmpty()) { "Spring Admin's login needs a spring.data.admin.base-path of its own, such as /admin." }
        val security = props.security
        val username = security.username?.takeIf { it.isNotBlank() }
        val password = security.password?.takeIf { it.isNotBlank() }
        check(username != null && password != null) {
            "Spring Admin needs a login: set spring.data.admin.security.username and password, " +
                "or define your own SecurityFilterChain bean named adminSecurityFilterChain."
        }
        val user =
            User
                .withUsername(username)
                // A password without a known {id} prefix is plain text, even one that starts with {
                .password(if (encoderIds.any { password.startsWith("{$it}") }) password else "{noop}$password")
                .roles(security.role)
                .build()
        // The error page of an admin URL too, or a logged-in admin's 404 would ask for the app's login
        val adminError =
            RequestMatcher { request ->
                val uri = (request.getAttribute(RequestDispatcher.ERROR_REQUEST_URI) as? String)?.removePrefix(request.contextPath)
                request.dispatcherType == DispatcherType.ERROR && uri != null && (uri == base || uri.startsWith("$base/"))
            }
        // The logo is on the login page too, so anyone may load it (when it's on this server)
        val logo =
            props.ui.logoUrl
                ?.takeIf { it.startsWith("/") && !it.startsWith("//") }
                ?.substringBefore('?')
                ?.substringBefore('#')
        // Its own page to return to after logging in, never one of the app's
        val requestCache = HttpSessionRequestCache().apply { setSessionAttrName(ADMIN_SAVED_REQUEST_KEY) }
        val successHandler =
            SavedRequestAwareAuthenticationSuccessHandler().apply {
                setDefaultTargetUrl(base)
                setRequestCache(requestCache)
            }
        val failureHandler = SimpleUrlAuthenticationFailureHandler("$base/login?error")
        val lockedUrl = "$base/login?locked"
        val throttle = security.loginLimit.takeIf { it.enabled }?.let { LoginThrottle(it.maxFailures, it.lockout) }
        val loginPost = pathPattern(HttpMethod.POST, "$base/login")
        val matchers = listOfNotNull(pathPattern(base), pathPattern("$base/**"), adminError, logo?.let { pathPattern(it) })
        http
            .securityMatcher(OrRequestMatcher(matchers))
            .authorizeHttpRequests {
                it
                    // The request that failed was already let in (or turned away) on its own
                    .dispatcherTypeMatchers(DispatcherType.ERROR)
                    .permitAll()
                    .requestMatchers(*listOfNotNull("$base/login", logo).toTypedArray())
                    .permitAll()
                    .anyRequest()
                    .hasRole(security.role)
            }.formLogin {
                it
                    .loginPage("$base/login")
                    .successHandler { request, response, auth ->
                        throttle?.reset(request.remoteAddr)
                        request.session.setAttribute(ADMIN_LAST_USED_KEY, System.currentTimeMillis())
                        successHandler.onAuthenticationSuccess(request, response, auth)
                    }.failureHandler { request, response, e ->
                        // Already counted when it came in
                        if (throttle?.isLocked(request.remoteAddr) == true) {
                            response.sendRedirect(request.contextPath + lockedUrl)
                        } else {
                            failureHandler.onAuthenticationFailure(request, response, e)
                        }
                    }
            }
            // Its own place in the session: the app's logins don't open the admin, and the admin's doesn't open the app
            .securityContext { it.securityContextRepository(adminContextRepository()) }
            .requestCache { it.requestCache(requestCache) }
            .logout {
                it
                    .logoutUrl("$base/logout")
                    .logoutSuccessUrl("$base/login?logout")
                    // The session may hold the app's own login too
                    .invalidateHttpSession(false)
            }
            // Tells the pages this login is in use, so they offer its log out
            .addFilterBefore({ request, response, chain ->
                request.setAttribute(BUILT_IN_LOGIN, true)
                chain.doFilter(request, response)
            }, LogoutFilter::class.java)
            // Only the admin user: no falling through to the app's own users. CSRF stays on (the forms send the token).
            .authenticationManager(ProviderManager(DaoAuthenticationProvider(InMemoryUserDetailsManager(user))))
        if (security.session.inMemory) {
            // The session may hold the app's own login too, so only the admin's ends, not the whole session.
            // The logo doesn't count as using the admin: the app's pages may show it as well.
            val logoRequest = logo?.let { pathPattern(it) }
            http.addFilterBefore({ request, response, chain ->
                request as HttpServletRequest
                if (logoRequest?.matches(request) != true) request.getSession(false)?.let { endIdleLogin(it, security.session.timeout) }
                chain.doFilter(request, response)
            }, SecurityContextHolderFilter::class.java)
        }
        if (throttle != null) {
            // A locked-out client's password isn't even checked. By remoteAddr, never a header the client could set:
            // behind a proxy, the app sets server.forward-headers-strategy so remoteAddr is the client's.
            http.addFilterBefore({ request, response, chain ->
                request as HttpServletRequest
                if (loginPost.matches(request) && !throttle.tryAcquire(request.remoteAddr)) {
                    (response as HttpServletResponse).sendRedirect(request.contextPath + lockedUrl)
                } else {
                    chain.doFilter(request, response)
                }
            }, UsernamePasswordAuthenticationFilter::class.java)
        }
        return http.build()
    }

    private fun endIdleLogin(
        session: HttpSession,
        timeout: Duration,
    ) {
        if (session.getAttribute(ADMIN_CONTEXT_KEY) == null) return
        val now = System.currentTimeMillis()
        val lastUsed = session.getAttribute(ADMIN_LAST_USED_KEY) as? Long ?: now
        if (now - lastUsed > timeout.toMillis()) {
            session.removeAttribute(ADMIN_CONTEXT_KEY)
        } else {
            session.setAttribute(ADMIN_LAST_USED_KEY, now)
        }
    }

    // Why the server's own session cookie, which these settings also shape, can't carry the admin's login
    private fun cookieProblem(
        props: AdminProperties,
        environment: Environment,
    ): String? {
        val name = environment.getProperty("server.servlet.session.cookie.name")
        val path = environment.getProperty("server.servlet.session.cookie.path")
        val adminPath = environment.getProperty("server.servlet.context-path", "").trimEnd('/') + props.basePath
        return when {
            // Both kinds of session would use this one cookie, and opening the admin would log out of the app
            !name.isNullOrBlank() -> {
                "server.servlet.session.cookie.name is set"
            }

            // The browser would never send it back to the admin
            !path.isNullOrBlank() && !"$adminPath/".startsWith(path.trimEnd('/') + "/") -> {
                "server.servlet.session.cookie.path doesn't cover the admin"
            }

            else -> {
                null
            }
        }
    }

    private fun adminContextRepository() =
        DelegatingSecurityContextRepository(
            RequestAttributeSecurityContextRepository(),
            HttpSessionSecurityContextRepository().apply { setSpringSecurityContextKey(ADMIN_CONTEXT_KEY) },
        )
}

// The ids Spring Security's default password encoder knows (PasswordEncoderFactories)
private val encoderIds =
    listOf(
        "bcrypt",
        "ldap",
        "MD4",
        "MD5",
        "noop",
        "pbkdf2",
        "pbkdf2@SpringSecurity_v5_8",
        "scrypt",
        "scrypt@SpringSecurity_v5_8",
        "SHA-1",
        "SHA-256",
        "sha256",
        "argon2",
        "argon2@SpringSecurity_v5_8",
    )

private const val SPRING_SESSION_FILTER = "org.springframework.session.web.http.SessionRepositoryFilter"
private const val ADMIN_CONTEXT_KEY = "SPRING_ADMIN_SECURITY_CONTEXT"
private const val ADMIN_LAST_USED_KEY = "SPRING_ADMIN_LAST_USED"
private const val ADMIN_SAVED_REQUEST_KEY = "SPRING_ADMIN_SAVED_REQUEST"

internal const val BUILT_IN_LOGIN = "com.paleblueapps.springadmin.builtInLogin"

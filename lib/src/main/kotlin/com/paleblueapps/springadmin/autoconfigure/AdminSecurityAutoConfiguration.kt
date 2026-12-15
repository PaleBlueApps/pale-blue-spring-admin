package com.paleblueapps.springadmin.autoconfigure

import jakarta.servlet.DispatcherType
import jakarta.servlet.RequestDispatcher
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.springframework.boot.autoconfigure.AutoConfiguration
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication
import org.springframework.context.annotation.Bean
import org.springframework.core.Ordered
import org.springframework.core.annotation.Order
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
import org.springframework.security.web.savedrequest.HttpSessionRequestCache
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher.pathPattern
import org.springframework.security.web.util.matcher.OrRequestMatcher
import org.springframework.security.web.util.matcher.RequestMatcher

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
class AdminSecurityAutoConfiguration {
    @Bean
    @ConditionalOnMissingBean(name = ["adminSecurityFilterChain"])
    // Before the app's catch-all chains, which would otherwise claim the admin's pages
    @Order(Ordered.HIGHEST_PRECEDENCE + 10)
    fun adminSecurityFilterChain(
        http: HttpSecurity,
        props: AdminProperties,
    ): SecurityFilterChain {
        val base = props.basePath.trimEnd('/')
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
                        successHandler.onAuthenticationSuccess(request, response, auth)
                    }.failureHandler { request, response, e ->
                        throttle?.recordFailure(request.remoteAddr)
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
        if (throttle != null) {
            // A locked-out client's password isn't even checked. By remoteAddr, never a header the client could set:
            // behind a proxy, the app sets server.forward-headers-strategy so remoteAddr is the client's.
            http.addFilterBefore({ request, response, chain ->
                request as HttpServletRequest
                if (loginPost.matches(request) && throttle.isLocked(request.remoteAddr)) {
                    (response as HttpServletResponse).sendRedirect(request.contextPath + lockedUrl)
                } else {
                    chain.doFilter(request, response)
                }
            }, UsernamePasswordAuthenticationFilter::class.java)
        }
        return http.build()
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

private const val ADMIN_CONTEXT_KEY = "SPRING_ADMIN_SECURITY_CONTEXT"
private const val ADMIN_SAVED_REQUEST_KEY = "SPRING_ADMIN_SAVED_REQUEST"

internal const val BUILT_IN_LOGIN = "com.paleblueapps.springadmin.builtInLogin"

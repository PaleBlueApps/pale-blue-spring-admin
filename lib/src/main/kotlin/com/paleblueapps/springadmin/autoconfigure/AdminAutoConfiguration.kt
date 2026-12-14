package com.paleblueapps.springadmin.autoconfigure

import com.paleblueapps.springadmin.core.AdminCrudService
import com.paleblueapps.springadmin.core.AdminEntityRegistry
import com.paleblueapps.springadmin.web.AdminEntityController
import com.paleblueapps.springadmin.web.AdminIndexController
import jakarta.persistence.EntityManager
import jakarta.persistence.EntityManagerFactory
import org.springframework.boot.autoconfigure.AutoConfiguration
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication
import org.springframework.boot.context.properties.EnableConfigurationProperties
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.ComponentScan
import org.springframework.orm.jpa.support.OpenEntityManagerInViewInterceptor
import org.springframework.util.ClassUtils
import org.springframework.web.servlet.config.annotation.InterceptorRegistry
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer

@AutoConfiguration
@ConditionalOnWebApplication
@ConditionalOnClass(EntityManager::class)
@EnableConfigurationProperties(AdminProperties::class)
@ConditionalOnProperty(
    prefix = "spring.data.admin",
    name = ["enabled"],
    havingValue = "true",
    matchIfMissing = true,
)
// Only the web package: scanning autoconfigure would load AdminSecurityAutoConfiguration too early
// and switch off Spring Boot's default security for the app's own pages
@ComponentScan(basePackages = ["com.paleblueapps.springadmin.web"])
class AdminAutoConfiguration(
    props: AdminProperties,
) {
    init {
        // Secured by default: without Spring Security there's nothing to log in with
        // HttpSecurity (spring-security-config) is what the admin's login is built with, not only the web filters
        val security = "org.springframework.security.config.annotation.web.builders.HttpSecurity"
        check(!props.security.enabled || ClassUtils.isPresent(security, null)) {
            "Spring Admin needs Spring Security to protect its pages: add spring-boot-starter-security, " +
                "or set spring.data.admin.security.enabled=false to secure them yourself."
        }
    }

    @Bean
    fun adminEntityRegistry(entityManager: EntityManager): AdminEntityRegistry = AdminEntityRegistry(entityManager)

    // Admin pages show linked records (names, related lists) that load lazily, so keep the
    // database session open while they render, even when the app sets spring.jpa.open-in-view=false.
    @Bean
    fun adminOpenEntityManagerInView(
        entityManagerFactory: EntityManagerFactory,
        props: AdminProperties,
    ): WebMvcConfigurer =
        object : WebMvcConfigurer {
            override fun addInterceptors(registry: InterceptorRegistry) {
                val interceptor = OpenEntityManagerInViewInterceptor().apply { this.entityManagerFactory = entityManagerFactory }
                registry.addWebRequestInterceptor(interceptor).addPathPatterns(props.basePath, props.basePath.trimEnd('/') + "/**")
            }
        }

    @Bean
    fun adminCrudService(
        entityManager: EntityManager,
        registry: AdminEntityRegistry,
    ): AdminCrudService = AdminCrudService(entityManager, registry)

    @Bean
    fun adminIndexController(
        registry: AdminEntityRegistry,
        props: AdminProperties,
    ) = AdminIndexController(registry, props)

    @Bean
    fun adminEntityController(
        crud: AdminCrudService,
        registry: AdminEntityRegistry,
        props: AdminProperties,
    ) = AdminEntityController(crud, registry, props)
}

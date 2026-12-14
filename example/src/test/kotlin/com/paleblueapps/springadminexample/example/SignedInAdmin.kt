package com.paleblueapps.springadminexample.example

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.boot.webmvc.test.autoconfigure.MockMvcBuilderCustomizer
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get

// Tests act as a logged-in admin submitting the admin's own forms (with their CSRF token).
// AdminSecurityTest turns this off to test the login itself.
@Configuration
@ConditionalOnProperty("test.signed-in-admin", havingValue = "true", matchIfMissing = true)
class SignedInAdmin {
    @Bean
    fun signedInAdminRequests() = MockMvcBuilderCustomizer { it.defaultRequest(get("/").with(user("admin").roles("ADMIN")).with(csrf())) }
}

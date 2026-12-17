package com.paleblueapps.springadmin.web

import com.paleblueapps.springadmin.autoconfigure.AdminProperties
import com.paleblueapps.springadmin.core.AdminEntityRegistry
import jakarta.servlet.http.HttpServletRequest
import org.springframework.security.web.csrf.CsrfToken
import org.springframework.stereotype.Controller
import org.springframework.ui.Model
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam

@Controller
// Without a trailing slash, as in AdminProperties
@RequestMapping(path = ["#{'\${spring.data.admin.base-path:/admin}'.replaceAll('/+$', '')}"])
class AdminIndexController(
    private val registry: AdminEntityRegistry,
    private val props: AdminProperties,
) {
    @GetMapping("")
    fun index(model: Model): String {
        model.addAttribute("title", props.ui.title)
        model.addAttribute("logoUrl", props.ui.logoUrl)
        model.addAttribute("entities", registry.all())
        model.addAttribute("basePath", props.basePath)
        model.addAttribute(
            "indexBeforeFragments",
            props.ui.indexFragments.beforeEntities
                .map(AdminIndexFragmentRef::parse),
        )
        model.addAttribute(
            "indexAfterFragments",
            props.ui.indexFragments.afterEntities
                .map(AdminIndexFragmentRef::parse),
        )
        return "sda/index"
    }

    // The login form posts back here, to Spring Security (see AdminSecurityAutoConfiguration)
    @GetMapping("login")
    fun login(
        @RequestParam(required = false) error: String?,
        @RequestParam(required = false) logout: String?,
        @RequestParam(required = false) locked: String?,
        request: HttpServletRequest,
        model: Model,
    ): String {
        // The form's token needs a session, whose cookie can't be sent once the page has started to go out.
        // Set by Spring Security, so its class is there whenever this attribute is.
        request.getAttribute("_csrf")?.let { (it as? CsrfToken)?.token }
        model.addAttribute("title", props.ui.title)
        model.addAttribute("logoUrl", props.ui.logoUrl)
        model.addAttribute("basePath", props.basePath)
        model.addAttribute("bare", true)
        model.addAttribute("loginError", error != null)
        model.addAttribute("loggedOut", logout != null)
        model.addAttribute("loginLocked", locked != null)
        model.addAttribute(
            "lockoutMinutes",
            props.security.loginLimit.lockout
                .toMinutes()
                .coerceAtLeast(1),
        )
        return "sda/login"
    }
}

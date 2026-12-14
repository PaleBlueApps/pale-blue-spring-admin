package com.paleblueapps.springadmin.web

import com.paleblueapps.springadmin.autoconfigure.BUILT_IN_LOGIN
import jakarta.servlet.http.HttpServletRequest
import org.springframework.web.bind.annotation.ControllerAdvice
import org.springframework.web.bind.annotation.ModelAttribute

// The logged-in user's name for the admin's header, when the app uses Spring Security
@ControllerAdvice(assignableTypes = [AdminIndexController::class, AdminEntityController::class])
class AdminUserAdvice {
    @ModelAttribute("adminUser")
    fun adminUser(request: HttpServletRequest): String? = request.userPrincipal?.name

    // Only the admin's own login has a log out here; an app's own security has its own
    @ModelAttribute("adminLogout")
    fun adminLogout(request: HttpServletRequest): Boolean = request.getAttribute(BUILT_IN_LOGIN) == true
}

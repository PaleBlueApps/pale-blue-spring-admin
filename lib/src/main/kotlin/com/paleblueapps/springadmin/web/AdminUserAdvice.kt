package com.paleblueapps.springadmin.web

import jakarta.servlet.http.HttpServletRequest
import org.springframework.web.bind.annotation.ControllerAdvice
import org.springframework.web.bind.annotation.ModelAttribute

// The logged-in user's name for the admin's header, when the app uses Spring Security
@ControllerAdvice(assignableTypes = [AdminIndexController::class, AdminEntityController::class])
class AdminUserAdvice {
    @ModelAttribute("adminUser")
    fun adminUser(request: HttpServletRequest): String? = request.userPrincipal?.name
}

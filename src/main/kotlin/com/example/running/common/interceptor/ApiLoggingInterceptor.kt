package com.example.running.common.interceptor

import io.github.oshai.kotlinlogging.KotlinLogging
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.springframework.stereotype.Component
import org.springframework.web.servlet.HandlerInterceptor
import org.springframework.web.servlet.HandlerMapping

@Component
class ApiLoggingInterceptor : HandlerInterceptor {
    private val log = KotlinLogging.logger {}

    override fun afterCompletion(
        request: HttpServletRequest,
        response: HttpServletResponse,
        handler: Any,
        ex: Exception?,
    ) {
        // 새 경로도 기본적으로 인증값, 쿼리, 요청·응답 본문을 기록하지 않는다.
        val route = request.getAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE) ?: request.requestURI
        log.info { "${request.method} $route -> ${response.status} [hidden]" }
    }
}

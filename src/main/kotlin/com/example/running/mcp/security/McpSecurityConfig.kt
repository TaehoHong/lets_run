package com.example.running.mcp.security

import com.example.running.mcp.config.McpEndpoints
import com.example.running.mcp.config.McpSettings
import com.fasterxml.jackson.databind.ObjectMapper
import io.modelcontextprotocol.spec.ProtocolVersions
import jakarta.servlet.FilterChain
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletRequestWrapper
import jakarta.servlet.http.HttpServletResponse
import org.springframework.beans.factory.ObjectProvider
import org.springframework.boot.context.properties.EnableConfigurationProperties
import org.springframework.boot.web.servlet.FilterRegistrationBean
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.core.annotation.Order
import org.springframework.core.Ordered
import org.springframework.http.HttpHeaders
import org.springframework.security.config.annotation.web.builders.HttpSecurity
import org.springframework.security.config.http.SessionCreationPolicy
import org.springframework.security.web.SecurityFilterChain
import org.springframework.security.web.access.intercept.AuthorizationFilter
import org.springframework.web.filter.OncePerRequestFilter
import java.util.Collections
import java.util.concurrent.Semaphore

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(McpSettings::class)
class McpSecurityConfig {
    @Bean
    @Order(1)
    fun mcpSecurityChain(
        http: HttpSecurity,
        settings: McpSettings,
        verifiers: ObjectProvider<McpTokenVerifier>,
        mapper: ObjectMapper,
    ): SecurityFilterChain = http
        .securityMatcher(McpEndpoints::matches)
        .csrf { it.disable() }
        .cors { it.disable() }
        .requestCache { it.disable() }
        .sessionManagement { it.sessionCreationPolicy(SessionCreationPolicy.STATELESS) }
        .logout { it.disable() }
        .addFilterBefore(McpEndpointFilter(settings, verifiers, mapper), AuthorizationFilter::class.java)
        .authorizeHttpRequests { it.anyRequest().permitAll() }
        .build()

    @Bean
    fun mcpQueryPrivacyFilter(settings: McpSettings) = FilterRegistrationBean(object : OncePerRequestFilter() {
        override fun doFilterInternal(request: HttpServletRequest, response: HttpServletResponse, chain: FilterChain) {
            if (request.queryString == null) {
                chain.doFilter(request, response)
                return
            }
            val path = McpEndpoints.path(request)
            val requiresNoQuery = when (path) {
                McpEndpoints.OAUTH_TOKEN, McpEndpoints.OAUTH_REVOKE, McpEndpoints.OAUTH_POLL,
                McpEndpoints.APP_PREVIEW_CODE -> request.method == "POST"
                McpEndpoints.OAUTH_OPEN -> true
                else -> McpEndpoints.matches(request)
            }
            if (settings.enabled && requiresNoQuery) {
                response.status = HttpServletResponse.SC_BAD_REQUEST
                return
            }
            val privateRequest = object : HttpServletRequestWrapper(request) {
                override fun getQueryString(): String? = null
            }
            chain.doFilter(privateRequest, response)
        }
    }).apply {
        setName("mcpQueryPrivacyFilter")
        order = Ordered.HIGHEST_PRECEDENCE + 10
        addUrlPatterns(
            McpEndpoints.TOOL, McpEndpoints.METADATA, McpEndpoints.APP_AUTHORIZATION_REQUESTS, McpEndpoints.APP_PREVIEW_CODE,
            *McpEndpoints.oauthPaths.toTypedArray(),
        )
    }
}

private class McpEndpointFilter(
    private val settings: McpSettings,
    private val verifiers: ObjectProvider<McpTokenVerifier>,
    private val mapper: ObjectMapper,
) : OncePerRequestFilter() {
    private val slots = Semaphore(settings.maxConcurrent)
    private var windowStart: Long? = null
    private var requestsInWindow = 0

    override fun doFilterInternal(request: HttpServletRequest, response: HttpServletResponse, chain: FilterChain) {
        if (!settings.enabled) {
            response.status = HttpServletResponse.SC_NOT_FOUND
            return
        }

        val origins = Collections.list(request.getHeaders(HttpHeaders.ORIGIN))
        if (origins.isNotEmpty() && origins.singleOrNull() !in settings.allowedOrigins) {
            response.status = HttpServletResponse.SC_FORBIDDEN
            return
        }
        if (McpEndpoints.path(request) == McpEndpoints.METADATA) {
            writeMetadata(request, response)
            return
        }

        response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store")
        val versions = Collections.list(request.getHeaders("MCP-Protocol-Version"))
        if (versions.isNotEmpty() && versions.singleOrNull() !in supportedVersions) {
            response.status = HttpServletResponse.SC_BAD_REQUEST
            return
        }
        if (!admitRequest() || !slots.tryAcquire()) {
            response.status = 429
            response.setHeader(HttpHeaders.RETRY_AFTER, "1")
            return
        }
        try {
            authorize(request, response, chain)
        } finally {
            slots.release()
        }
    }

    @Synchronized
    private fun admitRequest(): Boolean {
        val now = System.nanoTime()
        val start = windowStart
        if (start == null || now - start >= 1_000_000_000L) {
            windowStart = now
            requestsInWindow = 0
        }
        if (requestsInWindow >= settings.requestsPerSecond) return false
        requestsInWindow++
        return true
    }

    private fun authorize(request: HttpServletRequest, response: HttpServletResponse, chain: FilterChain) {
        val authorization = Collections.list(request.getHeaders(HttpHeaders.AUTHORIZATION))
        val token = authorization.singleOrNull()?.let { bearer.matchEntire(it)?.groupValues?.get(1) }
        if (token == null) {
            challenge(response, HttpServletResponse.SC_UNAUTHORIZED, if (authorization.isEmpty()) null else "invalid_token")
            return
        }
        val verifier = verifiers.ifUnique
        if (verifier == null) {
            challenge(response, HttpServletResponse.SC_UNAUTHORIZED, "invalid_token")
            return
        }
        val decision = try {
            verifier.verify(token)
        } catch (_: Exception) {
            response.status = HttpServletResponse.SC_SERVICE_UNAVAILABLE
            return
        }
        when (decision) {
            is McpAuthorization.Granted -> {
                request.setAttribute(McpAccess.KEY, decision.access)
                try {
                    chain.doFilter(request, response)
                } finally {
                    request.removeAttribute(McpAccess.KEY)
                }
            }
            McpAuthorization.InvalidToken -> challenge(response, HttpServletResponse.SC_UNAUTHORIZED, "invalid_token")
            McpAuthorization.InsufficientScope -> challenge(response, HttpServletResponse.SC_FORBIDDEN, "insufficient_scope")
        }
    }

    private fun challenge(response: HttpServletResponse, status: Int, error: String?) {
        response.status = status
        response.setHeader(HttpHeaders.WWW_AUTHENTICATE, buildString {
            append("Bearer resource_metadata=\"").append(settings.metadataUrl()).append('"')
            if (error != null) append(", error=\"").append(error).append('"')
            if (status == HttpServletResponse.SC_FORBIDDEN) append(", scope=\"").append(READ_SCOPE).append('"')
        })
    }

    private fun writeMetadata(request: HttpServletRequest, response: HttpServletResponse) {
        if (request.method != "GET") {
            response.status = HttpServletResponse.SC_METHOD_NOT_ALLOWED
            response.setHeader(HttpHeaders.ALLOW, "GET")
            return
        }
        response.contentType = "application/json"
        mapper.writeValue(response.outputStream, mapOf(
            "resource" to settings.resource.toString(),
            "authorization_servers" to listOf(settings.authorizationServer.toString()),
            "bearer_methods_supported" to listOf("header"),
            "scopes_supported" to listOf(READ_SCOPE),
        ))
    }

    private companion object {
        const val READ_SCOPE = "runs:read"
        val bearer = Regex("Bearer ([a-zA-Z0-9._~+/-]+=*)", RegexOption.IGNORE_CASE)
        val supportedVersions = setOf(
            ProtocolVersions.MCP_2025_03_26,
            ProtocolVersions.MCP_2025_06_18,
            ProtocolVersions.MCP_2025_11_25,
        )
    }
}

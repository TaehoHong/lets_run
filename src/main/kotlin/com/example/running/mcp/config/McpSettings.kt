package com.example.running.mcp.config

import jakarta.servlet.http.HttpServletRequest
import org.springframework.boot.context.properties.ConfigurationProperties
import java.net.URI
import java.time.Duration

internal object McpEndpoints {
    const val TOOL = "/mcp"
    const val METADATA = "/.well-known/oauth-protected-resource/mcp"
    const val OAUTH_METADATA = "/.well-known/oauth-authorization-server"
    const val OAUTH_AUTHORIZE = "/mcp/oauth/authorize"
    const val OAUTH_COMPLETE = "/mcp/oauth/complete"
    const val OAUTH_OPEN = "/mcp/oauth/open"
    const val OAUTH_POLL = "/mcp/oauth/poll"
    const val OAUTH_TOKEN = "/mcp/oauth/token"
    const val OAUTH_REVOKE = "/mcp/oauth/revoke"
    const val APP_AUTHORIZATION_REQUESTS = "/api/v1/mcp/authorization-requests"
    const val APP_PREVIEW_CODE = "$APP_AUTHORIZATION_REQUESTS/preview"

    val oauthPaths = setOf(OAUTH_METADATA, OAUTH_AUTHORIZE, OAUTH_COMPLETE, OAUTH_OPEN, OAUTH_POLL, OAUTH_TOKEN, OAUTH_REVOKE)

    fun path(request: HttpServletRequest): String = request.requestURI.removePrefix(request.contextPath)

    fun matches(request: HttpServletRequest): Boolean = when (path(request)) {
        TOOL, METADATA -> true
        else -> false
    }

    fun matchesOAuth(request: HttpServletRequest): Boolean = path(request) in oauthPaths
}

@ConfigurationProperties("runtaeho.mcp")
data class McpSettings(
    val enabled: Boolean = false,
    val resource: URI? = null,
    val authorizationServer: URI? = null,
    val allowedOrigins: Set<String> = emptySet(),
    val maxConcurrent: Int = 4,
    val requestsPerSecond: Int = 20,
    val requestTimeout: Duration = Duration.ofSeconds(5),
) {
    init {
        if (enabled) {
            require(resource.isHttpsEndpoint() && resource?.rawPath == McpEndpoints.TOOL) {
                "The MCP resource must be an absolute HTTPS URL ending in /mcp"
            }
            require(authorizationServer.isHttpsEndpoint()) { "MCP requires an HTTPS authorization server URL" }
            require(allowedOrigins.all { origin ->
                val uri = URI.create(origin)
                uri.isHttpsEndpoint() && uri.rawPath.isEmpty()
            }) { "MCP allowed origins must contain only the HTTPS scheme, host, and optional port" }
            require(maxConcurrent > 0 && requestsPerSecond > 0 && !requestTimeout.isNegative && !requestTimeout.isZero) {
                "MCP request limits must be positive"
            }
        }
    }

    internal fun metadataUrl(): String = requireNotNull(resource).resolve(McpEndpoints.METADATA).toASCIIString()

    private fun URI?.isHttpsEndpoint(): Boolean = this != null && scheme == "https" && host != null &&
        rawUserInfo == null && rawQuery == null && rawFragment == null
}

package com.example.running.mcp.oauth

import com.example.running.domain.user.repository.UserRepository
import com.example.running.domain.user.service.UserAgreementService
import com.example.running.mcp.config.McpEndpoints
import com.example.running.mcp.config.McpSettings
import org.springframework.beans.factory.ObjectProvider
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.boot.context.properties.ConfigurationProperties
import org.springframework.boot.context.properties.EnableConfigurationProperties
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.context.annotation.Profile
import org.springframework.core.annotation.Order
import org.springframework.security.config.annotation.web.builders.HttpSecurity
import org.springframework.security.config.http.SessionCreationPolicy
import org.springframework.security.web.SecurityFilterChain
import java.net.URI
import java.time.Clock

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(McpOAuthSettings::class)
internal class McpOAuthConfig {
    @Bean
    @Order(2)
    fun mcpOAuthPublicSecurity(http: HttpSecurity): SecurityFilterChain = http
        .securityMatcher(McpEndpoints::matchesOAuth)
        .csrf { it.disable() }
        .cors { it.disable() }
        .requestCache { it.disable() }
        .sessionManagement { it.sessionCreationPolicy(SessionCreationPolicy.STATELESS) }
        .logout { it.disable() }
        .headers {
            it.contentSecurityPolicy { headers ->
                headers.policyDirectives("default-src 'none'; frame-ancestors 'none'; base-uri 'none'")
            }
            it.addHeaderWriter { _, response -> response.setHeader("Referrer-Policy", "no-referrer") }
        }
        .authorizeHttpRequests { it.anyRequest().permitAll() }
        .build()
}

@Configuration(proxyBeanMethods = false)
@Profile("production")
@ConditionalOnProperty(name = ["runtaeho.mcp.enabled", "runtaeho.mcp.oauth.enabled"], havingValue = "true")
internal class LocalMcpOAuthConfig {
    @Bean
    fun mcpOAuthService(
        mcp: McpSettings,
        settings: McpOAuthSettings,
        users: UserRepository,
        terms: UserAgreementService,
        connections: McpConnectionRepository,
        clocks: ObjectProvider<Clock>,
    ) = McpOAuthService(mcp, settings, users, terms, connections, clocks.getIfUnique { Clock.systemUTC() })
}

@ConfigurationProperties("runtaeho.mcp.oauth")
internal data class McpOAuthSettings(
    val clients: Map<String, RegisteredMcpClient> = emptyMap(),
) {
    init {
        require(clients.size <= 32 && clients.keys.all { it.matches(Regex("[A-Za-z0-9_-]{1,100}")) }) {
            "Local MCP client IDs must be short preregistered identifiers"
        }
    }
}

internal data class RegisteredMcpClient(val name: String, val redirectUri: URI) {
    init {
        require(name.isNotBlank() && name.length <= 100)
        require(redirectUri.scheme == "https" && redirectUri.host != null && redirectUri.rawUserInfo == null &&
            redirectUri.rawQuery == null && redirectUri.rawFragment == null) {
            "Local MCP callbacks must be preregistered HTTPS URLs without query or fragment"
        }
    }
}

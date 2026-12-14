package com.example.running.mcp

import com.example.running.domain.common.enums.AuthorityType
import com.example.running.domain.running.enums.RunningRecordSource
import com.example.running.mcp.security.McpAccess
import com.example.running.mcp.security.McpAuthorization
import com.example.running.mcp.security.McpTokenVerifier
import com.example.running.security.service.TokenService
import io.modelcontextprotocol.server.McpStatelessServerFeatures.SyncToolSpecification
import io.modelcontextprotocol.spec.McpSchema
import org.junit.jupiter.api.Test
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.context.annotation.Import
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RestController
import java.net.http.HttpResponse
import java.util.concurrent.ConcurrentHashMap
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class McpAuthorizationHttpTest {
    @Test
    fun `application JWT and MCP token are restricted to their original audiences`() {
        startMcpHttpServer(*mcpEnabledProperties, sources = arrayOf(AuthBeans::class.java)).use { server ->
            val appToken = server.getBean(TokenService::class.java)
                .generateTokens(51L, "synthetic", true, AuthorityType.USER).accessToken
            val appRequest = mcpRequest(server, "/api/v1/users/me").header("Authorization", "Bearer $appToken").build()
            assertEquals(200, mcpClient.send(appRequest, HttpResponse.BodyHandlers.ofString()).statusCode())

            val mcpWithAppToken = postMcp(server, PROBE_CALL, "Bearer $appToken")
            assertEquals(401, mcpWithAppToken.statusCode())
            assertTrue(mcpWithAppToken.headers().firstValue("WWW-Authenticate").orElseThrow().contains("error=\"invalid_token\""))
            val appWithMcpToken = mcpRequest(server, "/api/v1/users/me").header("Authorization", "Bearer first-client").build()
            assertEquals(401, mcpClient.send(appWithMcpToken, HttpResponse.BodyHandlers.ofString()).statusCode())
        }
    }

    @Test
    fun `missing consent returns 403 with required scope instead of running the tool`() {
        startMcpHttpServer(*mcpEnabledProperties, sources = arrayOf(AuthBeans::class.java)).use { server ->
            val response = postMcp(server, PROBE_CALL, "Bearer no-consent")
            assertEquals(403, response.statusCode())
            assertTrue(response.headers().firstValue("WWW-Authenticate").orElseThrow()
                .contains("error=\"insufficient_scope\", scope=\"runs:read\""))
            assertEquals("", response.body())
        }
    }

    @Test
    fun `revoking one connection drops its current access token and leaves separate connections scoped`() {
        startMcpHttpServer(*mcpEnabledProperties, sources = arrayOf(AuthBeans::class.java)).use { server ->
            fun call(token: String) = postMcp(server, PROBE_CALL, "Bearer $token")
            fun result(token: String) = mcpJson(call(token))["result"]["content"].single()["text"].asText()

            assertEquals("71/LIVE", result("first-client"))
            assertEquals("92/APPLE_WATCH", result("other-member"))

            server.getBean(TestConnections::class.java).revoked.add("first-client")

            assertEquals(401, call("first-client").statusCode())
            assertEquals("71/WEAR_OS", result("second-client"))
            assertEquals("92/APPLE_WATCH", result("other-member"))
        }
    }

    @Configuration(proxyBeanMethods = false)
    @Import(ProtectedAppRoute::class)
    class AuthBeans {
        @Bean
        fun testConnections() = TestConnections()

        @Bean
        fun scopedProbe() = SyncToolSpecification(probeDefinition) { context, _ ->
            val access = McpAccess.require(context)
            McpSchema.CallToolResult.builder().addTextContent("${access.memberId}/${access.allowedSources.single()}").build()
        }
    }

    @RestController
    class ProtectedAppRoute {
        @GetMapping("/api/v1/users/me")
        fun me() = "app-authenticated"
    }

    class TestConnections : McpTokenVerifier {
        val revoked: MutableSet<String> = ConcurrentHashMap.newKeySet()

        override fun verify(token: String): McpAuthorization {
            if (token in revoked) return McpAuthorization.InvalidToken
            return when (token) {
                "first-client" -> granted(71, RunningRecordSource.LIVE)
                "second-client" -> granted(71, RunningRecordSource.WEAR_OS)
                "other-member" -> granted(92, RunningRecordSource.APPLE_WATCH)
                "no-consent" -> McpAuthorization.InsufficientScope
                else -> McpAuthorization.InvalidToken
            }
        }

        private fun granted(memberId: Long, source: RunningRecordSource): McpAuthorization =
            McpAuthorization.Granted(McpAccess(memberId, setOf(source)))
    }
}

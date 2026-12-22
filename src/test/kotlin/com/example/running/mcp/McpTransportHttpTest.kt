package com.example.running.mcp

import com.example.running.common.filter.RequestResponseWrapperFilter
import com.example.running.config.FilterConfig
import com.example.running.domain.running.enums.RunningRecordSource
import com.example.running.mcp.config.McpServerConfig
import com.example.running.mcp.security.McpAccess
import com.example.running.mcp.security.McpAuthorization
import com.example.running.mcp.security.McpSecurityConfig
import com.example.running.mcp.security.McpTokenVerifier
import com.example.running.security.SecurityConfig
import com.example.running.security.filter.AuthenticationFilter
import com.example.running.security.service.CustomAccessDeniedHandler
import com.example.running.security.service.JwtAuthenticationEntryPoint
import com.example.running.security.service.TokenService
import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.module.kotlin.jacksonObjectMapper
import io.modelcontextprotocol.server.McpStatelessServerFeatures.SyncToolSpecification
import io.modelcontextprotocol.spec.McpSchema
import org.junit.jupiter.api.Test
import org.springframework.boot.autoconfigure.EnableAutoConfiguration
import org.springframework.boot.autoconfigure.jdbc.DataSourceAutoConfiguration
import org.springframework.boot.autoconfigure.security.servlet.UserDetailsServiceAutoConfiguration
import org.springframework.boot.builder.SpringApplicationBuilder
import org.springframework.boot.web.servlet.context.ServletWebServerApplicationContext
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.context.annotation.Import
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration
import kotlin.test.assertEquals
import kotlin.test.assertFalse

class McpTransportHttpTest {
    @Test
    fun `enabled MCP returns a protected resource challenge without an app login response`() {
        startMcpHttpServer(*mcpEnabledProperties).use { server ->
            val response = postMcp(server, LIST_TOOLS)
            assertEquals(401, response.statusCode())
            assertEquals(
                "Bearer resource_metadata=\"https://mcp.example.test/.well-known/oauth-protected-resource/mcp\"",
                response.headers().firstValue("WWW-Authenticate").orElse(null),
            )
            val unwired = postMcp(server, LIST_TOOLS, "Bearer test-only")
            assertEquals(401, unwired.statusCode())
            assertEquals("", unwired.body())
        }
    }

    @Test
    fun `disabled MCP exposes neither tools nor authorization metadata even with a verifier present`() {
        startMcpHttpServer(sources = arrayOf(ProbeBeans::class.java)).use { server ->
            assertEquals(404, postMcp(server, LIST_TOOLS, "Bearer test-only").statusCode())
            val metadata = mcpClient.send(mcpRequest(server, "/.well-known/oauth-protected-resource/mcp").GET().build(),
                HttpResponse.BodyHandlers.ofString())
            assertEquals(404, metadata.statusCode())
        }
    }

    @Test
    fun `metadata is public and declares the configured resource issuer and scope`() {
        startMcpHttpServer(*mcpEnabledProperties).use { server ->
            val request = mcpRequest(server, "/.well-known/oauth-protected-resource/mcp").GET().build()
            val metadata = mcpJson(mcpClient.send(request, HttpResponse.BodyHandlers.ofString()))
            assertEquals("https://mcp.example.test/mcp", metadata["resource"].asText())
            assertEquals(listOf("https://auth.example.test"), metadata["authorization_servers"].map(JsonNode::asText))
            assertEquals(listOf("runs:read"), metadata["scopes_supported"].map(JsonNode::asText))
        }
    }

    @Test
    fun `legacy streamable HTTP negotiates initializes and returns one complete response for a scoped caller`() {
        startMcpHttpServer(
            *mcpEnabledProperties,
            "server.servlet.context-path=/backend",
            "runtaeho.mcp.allowed-origins[0]=https://client.example.test",
            sources = arrayOf(ProbeBeans::class.java),
        ).use { server ->
            val initialize = postMcp(server, """{
                "jsonrpc":"2.0","id":1,"method":"initialize","params":{
                  "protocolVersion":"2025-11-25","capabilities":{},"clientInfo":{"name":"synthetic","version":"1"}
                }
            }""", "Bearer test-only", origin = "https://client.example.test")
            assertEquals("2025-11-25", mcpJson(initialize)["result"]["protocolVersion"].asText())
            assertFalse(initialize.headers().firstValue("MCP-Session-Id").isPresent)

            val ack = postMcp(server, """{"jsonrpc":"2.0","method":"notifications/initialized"}""",
                "Bearer test-only", protocolVersion = "2025-11-25")
            assertEquals(202, ack.statusCode())
            assertEquals("", ack.body())

            val tools = mcpJson(postMcp(server, LIST_TOOLS, "Bearer test-only", protocolVersion = "2025-11-25"))
            assertEquals("probe", tools["result"]["tools"].single()["name"].asText())
            assertEquals(1, tools["id"].asInt())

            val call = mcpJson(postMcp(server, PROBE_CALL, "Bearer test-only", protocolVersion = "2025-11-25"))
            assertEquals(2, call["id"].asInt())
            assertEquals("71/LIVE", call["result"]["content"].single()["text"].asText())
        }
    }

    @Test
    fun `authenticated MCP rejects invalid origin and unsupported version headers without calling tools`() {
        startMcpHttpServer(*mcpEnabledProperties, sources = arrayOf(ProbeBeans::class.java)).use { server ->
            assertEquals(403, postMcp(server, PROBE_CALL, "Bearer test-only", origin = "https://untrusted.example.test").statusCode())
            assertEquals(400, postMcp(server, PROBE_CALL, "Bearer test-only", protocolVersion = "2026-07-28").statusCode())
        }
    }

    @Test
    fun `unknown tool and malformed request errors discard caller text`() {
        startMcpHttpServer(*mcpEnabledProperties, sources = arrayOf(ProbeBeans::class.java)).use { server ->
            val unknown = postMcp(server, PROBE_CALL.replace("probe", "caller-supplied-private-name"), "Bearer test-only")
            assertEquals(-32602, mcpJson(unknown)["error"]["code"].asInt())
            assertFalse(unknown.body().contains("caller-supplied-private-name"))

            val malformed = postMcp(server, "{caller-supplied-private-value", "Bearer test-only")
            assertEquals(400, malformed.statusCode())
            assertFalse(malformed.body().contains("caller-supplied-private-value"))

            val duplicated = PROBE_CALL.replace("\"arguments\":{}", "\"arguments\":{},\"arguments\":{}")
            assertEquals(400, postMcp(server, duplicated, "Bearer test-only").statusCode())
        }
    }

    @Configuration(proxyBeanMethods = false)
    class ProbeBeans {
        @Bean
        fun probeVerifier() = McpTokenVerifier { token ->
            if (token == "test-only") McpAuthorization.Granted(McpAccess(71, setOf(RunningRecordSource.LIVE)))
            else McpAuthorization.InvalidToken
        }

        @Bean
        fun probeTool() = SyncToolSpecification(probeDefinition) { context, _ ->
            val access = McpAccess.require(context)
            McpSchema.CallToolResult.builder().addTextContent("${access.memberId}/${access.allowedSources.single()}").build()
        }
    }
}

internal val mcpEnabledProperties = arrayOf(
    "runtaeho.mcp.enabled=true",
    "runtaeho.mcp.resource=https://mcp.example.test/mcp",
    "runtaeho.mcp.authorization-server=https://auth.example.test",
)
internal const val LIST_TOOLS = """{"jsonrpc":"2.0","id":1,"method":"tools/list"}"""
internal const val PROBE_CALL = """{"jsonrpc":"2.0","id":2,"method":"tools/call","params":{"name":"probe","arguments":{}}}"""
internal val probeDefinition = McpSchema.Tool.builder()
    .name("probe")
    .description("Synthetic read-only transport test")
    .inputSchema(McpSchema.JsonSchema("object", emptyMap(), emptyList(), false, null, null))
    .build()

private val responseMapper = jacksonObjectMapper().enable(com.fasterxml.jackson.databind.DeserializationFeature.FAIL_ON_TRAILING_TOKENS)

internal fun mcpJson(response: HttpResponse<String>): JsonNode {
    assertEquals(200, response.statusCode(), response.body())
    return responseMapper.readTree(response.body())
}

@Configuration(proxyBeanMethods = false)
@EnableAutoConfiguration(exclude = [DataSourceAutoConfiguration::class, UserDetailsServiceAutoConfiguration::class])
@Import(
    SecurityConfig::class, FilterConfig::class, AuthenticationFilter::class,
    JwtAuthenticationEntryPoint::class, CustomAccessDeniedHandler::class,
    McpServerConfig::class, McpSecurityConfig::class, RequestResponseWrapperFilter::class,
)
class McpHttpTestApplication {
    @Bean
    fun tokens(): TokenService = TokenService("local synthetic HTTP test signing key")
}

internal fun startMcpHttpServer(
    vararg properties: String,
    sources: Array<Class<*>> = emptyArray(),
    beans: Map<String, Any> = emptyMap(),
): ServletWebServerApplicationContext =
    SpringApplicationBuilder(McpHttpTestApplication::class.java, *sources)
        .initializers({ context -> beans.forEach(context.beanFactory::registerSingleton) })
        .run(
            "--server.address=127.0.0.1", "--server.port=0", "--spring.config.name=mcp-http-test",
            "--token.expiration.access=3600", "--token.expiration.refresh=7200",
            "--logging.level.io.modelcontextprotocol=OFF",
            *properties.map { "--$it" }.toTypedArray(),
        )
        as ServletWebServerApplicationContext

internal fun postMcp(
    server: ServletWebServerApplicationContext,
    json: String,
    authorization: String? = null,
    origin: String? = null,
    protocolVersion: String? = null,
): HttpResponse<String> {
    val request = mcpRequest(server, "/mcp")
        .header("Content-Type", "application/json")
        .header("Accept", "application/json, text/event-stream")
        .apply {
            if (authorization != null) header("Authorization", authorization)
            if (origin != null) header("Origin", origin)
            if (protocolVersion != null) header("MCP-Protocol-Version", protocolVersion)
        }
        .POST(HttpRequest.BodyPublishers.ofString(json))
        .build()
    return mcpClient.send(request, HttpResponse.BodyHandlers.ofString())
}

internal fun mcpRequest(server: ServletWebServerApplicationContext, path: String): HttpRequest.Builder =
    HttpRequest.newBuilder(URI("http://127.0.0.1:${server.webServer.port}${requireNotNull(server.servletContext).contextPath}$path"))
        .timeout(Duration.ofSeconds(10))

internal val mcpClient: HttpClient = HttpClient.newHttpClient()

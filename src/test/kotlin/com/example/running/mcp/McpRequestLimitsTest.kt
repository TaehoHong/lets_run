package com.example.running.mcp

import com.example.running.domain.running.enums.RunningRecordSource
import com.example.running.mcp.security.McpAccess
import com.example.running.mcp.security.McpAuthorization
import com.example.running.mcp.security.McpTokenVerifier
import io.modelcontextprotocol.server.McpStatelessServerFeatures.SyncToolSpecification
import io.modelcontextprotocol.spec.McpSchema
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.springframework.boot.test.system.CapturedOutput
import org.springframework.boot.test.system.OutputCaptureExtension
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@ExtendWith(OutputCaptureExtension::class)
class McpRequestLimitsTest {
    @Test
    fun `oversized body is rejected for both fixed length and chunked HTTP`() {
        startMcpHttpServer(*mcpEnabledProperties, sources = arrayOf(LimitBeans::class.java)).use { server ->
            val oversized = " ".repeat(64 * 1024) + PROBE_CALL
            assertEquals(413, postMcp(server, oversized, "Bearer test-only").statusCode())

            val chunked = mcpRequest(server, "/mcp")
                .header("Content-Type", "application/json")
                .header("Accept", "application/json, text/event-stream")
                .header("Authorization", "Bearer test-only")
                .POST(HttpRequest.BodyPublishers.ofInputStream { oversized.byteInputStream() })
                .build()
            assertEquals(413, mcpClient.send(chunked, HttpResponse.BodyHandlers.ofString()).statusCode())
        }
    }

    @Test
    fun `an oversized result is replaced by a JSON RPC error without partial success data`() {
        startMcpHttpServer(*mcpEnabledProperties, sources = arrayOf(LimitBeans::class.java)).use { server ->
            val response = mcpJson(postMcp(server, probeCall("large"), "Bearer test-only"))
            assertEquals(-32000, response["error"]["code"].asInt())
            assertFalse(response.hasNonNull("result"))
        }
    }

    @Test
    fun `concurrency excess is rejected and a timed out tool yields its slot without partial data`(output: CapturedOutput) {
        startMcpHttpServer(
            *mcpEnabledProperties,
            "runtaeho.mcp.max-concurrent=1",
            "runtaeho.mcp.request-timeout=2s",
            sources = arrayOf(LimitBeans::class.java),
        ).use { server ->
            val probe = server.getBean(BlockingProbe::class.java)
            val first = CompletableFuture.supplyAsync { postMcp(server, probeCall("block"), "Bearer test-only") }
            try {
                assertTrue(probe.entered.await(5, TimeUnit.SECONDS))
                assertEquals(429, postMcp(server, PROBE_CALL, "Bearer test-only").statusCode())

                val timeout = mcpJson(first.get(8, TimeUnit.SECONDS))
                assertEquals("Request timed out. Narrow the requested range.", timeout["error"]["message"].asText())
                assertFalse(timeout.hasNonNull("result"))
                assertTrue(probe.interrupted.await(3, TimeUnit.SECONDS))

                val subsequent = mcpJson(postMcp(server, PROBE_CALL, "Bearer test-only"))
                assertEquals("complete", subsequent["result"]["content"].single()["text"].asText())
                assertFalse(output.all.contains("caller-supplied content from a canceled operation"))
            } finally {
                probe.release.countDown()
            }
        }
    }

    @Test
    fun `burst above the global request rate receives retry guidance`() {
        startMcpHttpServer(
            *mcpEnabledProperties,
            "runtaeho.mcp.requests-per-second=1",
            sources = arrayOf(LimitBeans::class.java),
        ).use { server ->
            assertEquals(200, postMcp(server, LIST_TOOLS, "Bearer test-only").statusCode())
            val second = postMcp(server, LIST_TOOLS, "Bearer test-only")
            assertEquals(429, second.statusCode())
            assertEquals("1", second.headers().firstValue("Retry-After").orElse(null))
        }
    }

    @Configuration(proxyBeanMethods = false)
    class LimitBeans {
        @Bean
        fun verifier() = McpTokenVerifier { token ->
            if (token == "test-only") McpAuthorization.Granted(McpAccess(71, setOf(RunningRecordSource.LIVE)))
            else McpAuthorization.InvalidToken
        }

        @Bean
        fun blockingProbe() = BlockingProbe()

        @Bean
        fun limitProbe(probe: BlockingProbe): SyncToolSpecification {
            val tool = McpSchema.Tool.builder()
                .name("probe")
                .inputSchema(mapOf("type" to "object", "properties" to mapOf("mode" to mapOf("type" to "string"))))
                .build()
            return SyncToolSpecification(tool) { _, request ->
                val result = when (request.arguments()["mode"]) {
                    "block" -> probe.block()
                    "large" -> "content".repeat(40_000)
                    else -> "complete"
                }
                McpSchema.CallToolResult.builder().addTextContent(result).build()
            }
        }
    }

    class BlockingProbe {
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val interrupted = CountDownLatch(1)

        fun block(): String {
            entered.countDown()
            try {
                release.await()
            } catch (_: InterruptedException) {
                interrupted.countDown()
                throw IllegalStateException("caller-supplied content from a canceled operation")
            }
            return "late result"
        }
    }

    private fun probeCall(mode: String): String = PROBE_CALL.replace("\"arguments\":{}", "\"arguments\":{\"mode\":\"$mode\"}")
}

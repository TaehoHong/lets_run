package com.example.running.mcp.config

import com.example.running.mcp.security.McpAccess
import com.fasterxml.jackson.core.JsonParser
import com.fasterxml.jackson.core.StreamReadConstraints
import com.fasterxml.jackson.databind.DeserializationFeature
import com.fasterxml.jackson.databind.ObjectMapper
import io.modelcontextprotocol.common.McpTransportContext
import io.modelcontextprotocol.json.McpJsonDefaults
import io.modelcontextprotocol.json.McpJsonMapper
import io.modelcontextprotocol.json.jackson2.JacksonMcpJsonMapper
import io.modelcontextprotocol.json.schema.JsonSchemaValidator
import io.modelcontextprotocol.server.McpServer
import io.modelcontextprotocol.server.McpStatelessServerFeatures.SyncToolSpecification
import io.modelcontextprotocol.server.McpStatelessServerHandler
import io.modelcontextprotocol.server.transport.HttpServletStatelessServerTransport
import io.modelcontextprotocol.spec.McpSchema
import io.modelcontextprotocol.spec.McpSchema.JSONRPCResponse
import io.modelcontextprotocol.spec.McpStatelessServerTransport
import org.springframework.beans.factory.ObjectProvider
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.boot.web.servlet.ServletRegistrationBean
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import reactor.core.publisher.Mono
import reactor.core.scheduler.Scheduler
import reactor.core.scheduler.Schedulers

@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(prefix = "runtaeho.mcp", name = ["enabled"], havingValue = "true")
class McpServerConfig {
    @Bean(destroyMethod = "dispose")
    fun mcpScheduler(settings: McpSettings): Scheduler =
        Schedulers.newBoundedElastic(settings.maxConcurrent, 1, "mcp-request")

    @Bean
    fun mcpServlet(
        appMapper: ObjectMapper,
        settings: McpSettings,
        mcpScheduler: Scheduler,
        tools: ObjectProvider<SyncToolSpecification>,
    ): ServletRegistrationBean<HttpServletStatelessServerTransport> {
        val mapper = JacksonMcpJsonMapper(appMapper.copy().apply {
            enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            factory.enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION)
            factory.setStreamReadConstraints(StreamReadConstraints.builder().maxNestingDepth(40).build())
        })
        val servlet = HttpServletStatelessServerTransport.builder()
            .jsonMapper(mapper)
            .messageEndpoint(McpEndpoints.TOOL)
            .maxRequestSize(MAX_REQUEST_BYTES)
            .contextExtractor(McpAccess::extract)
            .build()

        McpServer.sync(LimitedMcpTransport(servlet, mapper, settings, mcpScheduler))
            .jsonMapper(mapper)
            .jsonSchemaValidator(SanitizedSchemaValidator(McpJsonDefaults.getSchemaValidator()))
            .immediateExecution(true)
            .validateToolInputs(false)
            .serverInfo("RunTaeho", "1.0.0")
            .capabilities(McpSchema.ServerCapabilities.builder().tools(false).build())
            .tools(tools.orderedStream().toList())
            .build()

        return ServletRegistrationBean(servlet, McpEndpoints.TOOL).apply { setName("mcp") }
    }

    private companion object {
        const val MAX_REQUEST_BYTES = 64 * 1024
    }
}

private class SanitizedSchemaValidator(
    private val delegate: JsonSchemaValidator,
) : JsonSchemaValidator by delegate {
    override fun validate(
        schema: Map<String, Any>,
        structuredContent: Any,
    ): JsonSchemaValidator.ValidationResponse {
        val result = delegate.validate(schema, structuredContent)
        return if (result.valid()) result else JsonSchemaValidator.ValidationResponse.asInvalid("Invalid output structure")
    }
}

private class LimitedMcpTransport(
    private val delegate: McpStatelessServerTransport,
    private val mapper: McpJsonMapper,
    private val settings: McpSettings,
    private val scheduler: Scheduler,
) : McpStatelessServerTransport by delegate {
    override fun setMcpHandler(handler: McpStatelessServerHandler) {
        delegate.setMcpHandler(object : McpStatelessServerHandler {
            override fun handleRequest(context: McpTransportContext, request: McpSchema.JSONRPCRequest): Mono<JSONRPCResponse> =
                Mono.fromSupplier {
                    // Complete the SDK's synchronous execution inside the worker. Only sanitized
                    // responses may reach Reactor if timeout has already canceled the outer request.
                    try {
                        sanitize(request, checkNotNull(handler.handleRequest(context, request).block()))
                    } catch (_: Exception) {
                        error(request, McpSchema.ErrorCodes.INTERNAL_ERROR, "Internal error")
                    }
                }
                    .subscribeOn(scheduler)
                    .timeout(settings.requestTimeout, Mono.fromSupplier {
                        error(request, LIMIT_EXCEEDED, "Request timed out. Narrow the requested range.")
                    })
                    .onErrorReturn(error(request, McpSchema.ErrorCodes.INTERNAL_ERROR, "Internal error"))

            override fun handleNotification(
                context: McpTransportContext,
                notification: McpSchema.JSONRPCNotification,
            ): Mono<Void> = Mono.defer { handler.handleNotification(context, notification) }
                .subscribeOn(scheduler)
                .timeout(settings.requestTimeout)
                .onErrorResume { Mono.empty() }
        })
    }

    private fun sanitize(request: McpSchema.JSONRPCRequest, response: JSONRPCResponse): JSONRPCResponse {
        val sdkError = response.error()
        if (sdkError != null) {
            val safeMessage = when (sdkError.code()) {
                McpSchema.ErrorCodes.METHOD_NOT_FOUND -> "Method not found"
                McpSchema.ErrorCodes.INVALID_PARAMS -> "Invalid parameters"
                McpSchema.ErrorCodes.INVALID_REQUEST -> "Invalid request"
                else -> return error(request, McpSchema.ErrorCodes.INTERNAL_ERROR, "Internal error")
            }
            return error(request, sdkError.code(), safeMessage)
        }
        if (mapper.writeValueAsBytes(response).size > MAX_RESPONSE_BYTES) {
            return error(request, LIMIT_EXCEEDED, "Result exceeds the response limit. Narrow the requested range.")
        }
        return response
    }

    private fun error(request: McpSchema.JSONRPCRequest, code: Int, message: String): JSONRPCResponse =
        JSONRPCResponse.error(request.id(), JSONRPCResponse.JSONRPCError(code, message))

    private companion object {
        const val LIMIT_EXCEEDED = -32000
        const val MAX_RESPONSE_BYTES = 256 * 1024
    }
}

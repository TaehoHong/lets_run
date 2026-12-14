package com.example.running.mcp.tools

import com.example.running.domain.running.service.RunningAnalysisService
import com.example.running.domain.running.service.RunningAnalysisService.Companion.supportedSources
import com.example.running.domain.running.service.dto.RunAnalysisError
import com.example.running.domain.running.service.dto.RunAnalysisException
import com.example.running.mcp.security.McpAccess
import com.fasterxml.jackson.databind.ObjectMapper
import io.github.oshai.kotlinlogging.KotlinLogging
import io.modelcontextprotocol.server.McpStatelessServerFeatures.SyncToolSpecification
import io.modelcontextprotocol.spec.McpSchema
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import java.util.concurrent.TimeUnit.NANOSECONDS

@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(prefix = "runtaeho.mcp", name = ["enabled"], havingValue = "true")
class RunningTools(private val analysis: RunningAnalysisService, private val mapper: ObjectMapper) {
    @Bean
    fun searchRuns(): SyncToolSpecification = tool(
        "search_runs",
        "Find the connected member's completed runs, ordered by latest start time and ID. Filter bounds are inclusive except toExclusive.",
        RunningToolSchemas.searchInput,
        RunningToolSchemas.searchOutput,
    ) { access, args ->
        val filter = args.filter()
        analysis.searchRuns(access.memberId, access.allowedSources, filter, args.limit(), args.cursor()).toToolResult(filter)
    }

    @Bean
    fun getRunDetails(): SyncToolSpecification = tool(
        "get_run_details",
        "Get one accessible run's summary, kilometer and remainder splits when available, and split quality.",
        RunningToolSchemas.detailsInput,
        RunningToolSchemas.detailsOutput,
    ) { access, args ->
        analysis.getRunDetails(access.memberId, access.allowedSources, args.runId()).toToolResult()
    }

    @Bean
    fun compareRuns(): SyncToolSpecification = tool(
        "compare_runs",
        "Compare two selections of accessible runs. Each group uses run IDs or one filter. Differences are group B minus group A.",
        RunningToolSchemas.compareInput,
        RunningToolSchemas.compareOutput,
    ) { access, args ->
        val groupA = args.group("groupA")
        val groupB = args.group("groupB")
        analysis.compareRuns(access.memberId, access.allowedSources, groupA, groupB).toToolResult(groupA, groupB)
    }

    @Bean
    fun getRunningTrends(): SyncToolSpecification = tool(
        "get_running_trends",
        "Group accessible runs by local calendar days, Monday-start weeks, or months. Includes empty and partial buckets.",
        RunningToolSchemas.trendsInput,
        RunningToolSchemas.trendsOutput,
    ) { access, args ->
        val filter = args.filter()
        val interval = args.interval()
        analysis.getRunningTrends(access.memberId, access.allowedSources, filter, interval).toToolResult(filter, interval)
    }

    private fun tool(
        name: String,
        description: String,
        input: ToolSchema,
        output: ToolSchema,
        execute: (McpAccess, RunningToolArguments) -> Map<String, Any?>,
    ): SyncToolSpecification {
        val definition = McpSchema.Tool.builder(name, input)
            .description(description)
            .outputSchema(output)
            .annotations(McpSchema.ToolAnnotations.builder()
                .readOnlyHint(true)
                .destructiveHint(false)
                .idempotentHint(true)
                .openWorldHint(false)
                .build())
            .build()

        return SyncToolSpecification(definition) { context, request ->
            val startedAt = System.nanoTime()
            var outcome = "OK"
            try {
                val access = McpAccess.require(context)
                if (access.allowedSources.none { it in supportedSources }) {
                    outcome = "INSUFFICIENT_SOURCE_SCOPE"
                    return@SyncToolSpecification failure(outcome, "This connection has no approved running-record sources.")
                }
                val arguments = RunningToolArguments(request.arguments().orEmpty(), input)
                val result = execute(access, arguments) + resultMetadata
                McpSchema.CallToolResult.builder()
                    .structuredContent(result)
                    .addTextContent(mapper.writeValueAsString(result))
                    .build()
            } catch (error: RunAnalysisException) {
                outcome = error.code.name
                failure(outcome, when (error.code) {
                    RunAnalysisError.INVALID_ARGUMENT -> "Check the tool input schema and supply valid argument values."
                    RunAnalysisError.RUN_NOT_FOUND -> "Run not found."
                    RunAnalysisError.LIMIT_EXCEEDED -> "The requested result exceeds the processing limit. Narrow the requested range."
                })
            } catch (_: Exception) {
                outcome = "TOOL_FAILED"
                failure(outcome, "The running query could not be completed.")
            } finally {
                val elapsedMs = NANOSECONDS.toMillis(System.nanoTime() - startedAt)
                logger.info { "mcp_tool=$name elapsed_ms=$elapsedMs outcome=$outcome" }
            }
        }
    }

    private fun failure(code: String, message: String): McpSchema.CallToolResult = McpSchema.CallToolResult.builder()
        .isError(true)
        .addTextContent(mapper.writeValueAsString(mapOf("code" to code, "message" to message)))
        .build()

    private companion object {
        val logger = KotlinLogging.logger {}
        val resultMetadata = mapOf(
            "coverage" to "Only records available to this connection are included. App statistics may differ.",
            "units" to mapOf(
                "distance" to "m", "duration" to "s", "pace" to "s/km", "heartRate" to "bpm", "cadence" to "steps/min",
            ),
        )
    }
}

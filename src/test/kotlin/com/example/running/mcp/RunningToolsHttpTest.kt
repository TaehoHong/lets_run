package com.example.running.mcp

import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import com.example.running.domain.running.enums.RunningRecordSource
import com.example.running.domain.running.enums.RunningRecordingMethod
import com.example.running.domain.running.repository.RunAnalysisItem
import com.example.running.domain.running.repository.RunAnalysisPosition
import com.example.running.domain.running.repository.RunAnalysisRow
import com.example.running.domain.running.repository.RunningRecordItemQueryRepository
import com.example.running.domain.running.repository.RunningRecordRepository
import com.example.running.domain.running.service.RunningAnalysisService
import com.example.running.domain.running.service.dto.RunAnalysisFilter
import com.example.running.mcp.security.McpAccess
import com.example.running.mcp.security.McpAuthorization
import com.example.running.mcp.security.McpTokenVerifier
import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.module.kotlin.jacksonObjectMapper
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import org.mockito.Mockito.mock
import org.slf4j.LoggerFactory
import org.springframework.boot.web.servlet.context.ServletWebServerApplicationContext
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.ComponentScan
import org.springframework.context.annotation.Configuration
import java.time.OffsetDateTime
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class RunningToolsHttpTest {
    private val mapper = jacksonObjectMapper()
    private lateinit var server: ServletWebServerApplicationContext

    @BeforeAll
    fun start() {
        server = startMcpHttpServer(
            "runtaeho.mcp.enabled=true",
            "runtaeho.mcp.resource=https://mcp.example.test/mcp",
            "runtaeho.mcp.authorization-server=https://auth.example.test",
            "runtaeho.mcp.requests-per-second=100",
            sources = arrayOf(TestBeans::class.java),
        )
    }

    @AfterAll
    fun close() {
        if (::server.isInitialized) server.close()
    }

    @Test
    fun `the server advertises four closed read-only tool contracts`() {
        val tools = request("tools/list").path("tools")

        assertEquals(
            setOf("search_runs", "get_run_details", "compare_runs", "get_running_trends"),
            tools.map { it.path("name").asText() }.toSet(),
        )
        assertEquals(4, tools.size())
        tools.forEach { tool ->
            assertTrue(tool.at("/annotations/readOnlyHint").booleanValue())
            assertEquals("object", tool.at("/inputSchema/type").textValue())
            assertEquals(mapper.readTree("false"), tool.at("/inputSchema/additionalProperties"))
            assertEquals("object", tool.at("/outputSchema/type").textValue())
            assertEquals(mapper.readTree("false"), tool.at("/outputSchema/additionalProperties"))
            assertFalse(tool.at("/inputSchema/properties").has("memberId"))
        }
        val byName = tools.associateBy { it.path("name").textValue() }
        val dateFields = setOf("from", "toExclusive", "timeZone")
        val search = byName.getValue("search_runs")
        assertEquals(dateFields + setOf("limit", "cursor"), search.at("/inputSchema/properties").fieldNames().asSequence().toSet())
        assertEquals(
            dateFields + "interval",
            byName.getValue("get_running_trends").at("/inputSchema/properties").fieldNames().asSequence().toSet(),
        )
        val comparisonFilter = byName.getValue("compare_runs").at("/inputSchema/properties/groupA/properties/filter/properties")
        assertEquals(dateFields, comparisonFilter.fieldNames().asSequence().toSet())
        val sourceOptions = search.at("/outputSchema/properties/runs/items/properties/source/enum")
        assertEquals(setOf("APPLE_WATCH", "GARMIN", "HEALTH", "LIVE", "WEAR_OS"), sourceOptions.map { it.textValue() }.toSet())
    }

    @ParameterizedTest
    @CsvSource(
        delimiter = '|',
        value = [
            "get_run_details | {\"runId\":\"41\"}",
            "get_run_details | {\"runId\":41.0}",
            "get_run_details | {\"runId\":9223372036854775808}",
            "get_run_details | {\"runId\":null}",
            "get_run_details | {\"runId\":41,\"memberId\":999}",
            "get_run_details | {\"runId\":41,\"private-marker\":\"private-marker\"}",
            "search_runs | {\"from\":\"2026-01-01\",\"toExclusive\":\"2026-02-01\",\"timeZone\":\"+09:00\"}",
            "search_runs | {\"from\":\"2026-02-30\",\"toExclusive\":\"2026-03-01\",\"timeZone\":\"Asia/Seoul\"}",
            "search_runs | {\"timeZone\":\"Asia/Seoul\"}",
            "search_runs | {\"from\":\"2026-01-01\",\"timeZone\":\"Asia/Seoul\",\"sources\":[\"GARMIN\"]}",
            "search_runs | {\"from\":\"2026-01-01\",\"timeZone\":\"Asia/Seoul\",\"minDistanceMeters\":1000}",
            "compare_runs | {\"groupA\":{\"runIds\":[41],\"filter\":{},\"private-marker\":1},\"groupB\":{\"runIds\":[41]}}",
            "compare_runs | {\"groupA\":{\"filter\":{\"from\":\"2026-01-01\",\"timeZone\":\"Asia/Seoul\",\"shoeId\":7}},\"groupB\":{\"runIds\":[41]}}",
            "get_running_trends | {\"from\":\"2026-01-01\",\"toExclusive\":\"2026-02-01\",\"timeZone\":\"Asia/Seoul\",\"interval\":\"WEEK\"}",
            "get_running_trends | {\"from\":\"2026-01-01\",\"timeZone\":\"Asia/Seoul\",\"interval\":\"week\",\"minHeartRateBpm\":150}",
        ],
    )
    fun `invalid arguments return a safe tool error`(tool: String, arguments: String) {
        val response = call(tool, arguments)

        assertEquals("INVALID_ARGUMENT", errorCode(response))
        assertFalse(response.toString().contains("private-marker"))
    }

    @Test
    fun `all tools return equivalent text and structured results from mixed sources`() {
        val search = payload(call("search_runs", """{
            "from":"2026-01-01","toExclusive":"2026-01-19","timeZone":"Asia/Seoul"
        }""", MEMBER_A_ALL_SOURCES))
        assertEquals(listOf(44, 78, 41, 43, 42, 77, 79), search.path("runs").map { it.path("runId").intValue() })
        assertEquals(
            listOf("GARMIN", "WEAR_OS", "LIVE", "HEALTH", "LIVE", "APPLE_WATCH", "APPLE_WATCH"),
            search.path("runs").map { it.path("source").textValue() },
        )

        val details = payload(call("get_run_details", """{"runId":77}""", MEMBER_A_ALL_SOURCES))
        assertEquals("APPLE_WATCH", details.at("/run/source").textValue())
        assertEquals("COMPLETE", details.path("splitQuality").textValue())
        assertEquals(listOf(1000, 1000, 360), details.path("splits").map { it.path("distanceMeters").intValue() })
        assertEquals(listOf(300.0, 300.0, 108.0), details.path("splits").map { it.path("durationSec").doubleValue() })
        assertTrue(details.at("/splits/2/heartRateBpm").isNull)
        assertFalse(details.toString().contains("latitude"))
        assertFalse(details.toString().contains("longitude"))

        val comparison = payload(call("compare_runs", """{
            "groupA":{"runIds":[42,43,43]},"groupB":{"filter":{
                "from":"2026-01-06","timeZone":"Asia/Seoul"
            }}
        }""", MEMBER_A_ALL_SOURCES))
        assertEquals(2, comparison.at("/groupA/runCount").intValue())
        assertEquals(375.0, comparison.at("/groupA/paceSecPerKm").doubleValue())
        assertEquals(1, comparison.at("/groupA/missingHeartRateCount").intValue())
        assertEquals(1, comparison.at("/groupB/runCount").intValue())
        assertEquals(720, comparison.at("/groupB/durationSec").intValue())
        assertEquals("2026-01-07", comparison.at("/selection/groupB/filter/toExclusive").textValue())
        assertEquals(-15.0, comparison.at("/delta/paceSecPerKm").doubleValue())
        assertEquals(0, comparison.path("overlapCount").intValue())

        val trends = payload(call("get_running_trends", """{
            "from":"2026-01-01","toExclusive":"2026-01-19","timeZone":"Asia/Seoul","interval":"week"
        }""", MEMBER_A_ALL_SOURCES))
        assertEquals(listOf("2025-12-29", "2026-01-05", "2026-01-12"), trends.path("buckets").map { it.path("from").textValue() })
        assertEquals(listOf(4, 3, 0), trends.path("buckets").map { it.path("runCount").intValue() })
        assertEquals(listOf(7359, 5860, 0), trends.path("buckets").map { it.path("distanceMeters").intValue() })
        assertEquals(listOf(2, 2, 0), trends.path("buckets").map { it.path("activeDayCount").intValue() })
        assertTrue(trends.at("/buckets/0/isPartial").booleanValue())
        assertTrue(trends.at("/buckets/2/paceSecPerKm").isNull)
    }

    @Test
    fun `search accepts one local date or a half-open range and returns an empty page when unmatched`() {
        val day = payload(call("search_runs", """{
            "from":"2026-02-07","timeZone":"Asia/Seoul"
        }"""))
        assertEquals(listOf(40), day.path("runs").map { it.path("runId").intValue() })
        assertEquals("2026-02-08", day.at("/filter/toExclusive").textValue())

        val range = payload(call("search_runs", """{
            "from":"2026-02-01","toExclusive":"2026-02-07","timeZone":"Asia/Seoul"
        }"""))
        assertEquals(listOf(39), range.path("runs").map { it.path("runId").intValue() })

        val page = payload(call("search_runs", """{
            "from":"2026-02-08","timeZone":"Asia/Seoul"
        }"""))

        assertEquals(mapper.readTree("[]"), page.path("runs"))
        assertTrue(page.path("nextCursor").isNull)
    }

    @Test
    fun `a date-only trends query is limited by its connection source grant`() {
        val trends = payload(call("get_running_trends", """{
            "from":"2026-01-05","timeZone":"Asia/Seoul","interval":"day"
        }"""))

        val bucket = trends.path("buckets").single()
        assertEquals("2026-01-06", trends.at("/filter/toExclusive").textValue())
        assertEquals(1, bucket.path("runCount").intValue())
        assertEquals(2360, bucket.path("distanceMeters").intValue())
    }

    @Test
    fun `a complete kilometer split preserves separate trailing stationary time`() {
        val details = payload(call("get_run_details", """{"runId":45}"""))

        assertEquals("TRAILING_STATIONARY", details.path("splitQuality").textValue())
        assertEquals(30, details.path("unallocatedDurationSec").intValue())
        assertEquals(330, details.at("/run/durationSec").intValue())
        assertEquals(300.0, details.at("/splits/0/durationSec").doubleValue())
    }

    @Test
    fun `a connection without approved sources can discover tools but receives a scope error on query`() {
        val token = "Bearer run-no-sources"
        assertEquals(4, request("tools/list", token = token).path("tools").size())

        val response = call("search_runs", """{
            "from":"2026-02-01","toExclusive":"2026-03-01","timeZone":"Asia/Seoul"
        }""", token)

        assertEquals("INSUFFICIENT_SOURCE_SCOPE", errorCode(response))
    }

    @Test
    fun `query failure keeps private exception text out of the tool response and log`() {
        val logger = LoggerFactory.getLogger("com.example.running.mcp.tools.RunningTools") as Logger
        val output = ListAppender<ILoggingEvent>().also { it.start() }
        logger.addAppender(output)
        try {
            val response = call("get_run_details", """{"runId":666}""")

            assertEquals("TOOL_FAILED", errorCode(response))
            assertFalse(response.toString().contains("private-marker"))
            val event = output.list.single()
            assertTrue(Regex("mcp_tool=get_run_details elapsed_ms=\\d+ outcome=TOOL_FAILED").matches(event.formattedMessage))
            assertEquals(null, event.throwableProxy)
        } finally {
            logger.detachAppender(output)
            output.stop()
        }
    }

    @Test
    fun `member scope and withdrawal apply to each tool request`() {
        val own = payload(call("get_run_details", """{"runId":41}"""))
        val foreign = call("get_run_details", """{"runId":99}""")
        val hidden = call("get_run_details", """{"runId":77}""")
        val absent = call("get_run_details", """{"runId":100}""")

        assertEquals(41, own.at("/run/runId").intValue())
        assertEquals("RUN_NOT_FOUND", errorCode(foreign))
        assertEquals(foreign, hidden)
        assertEquals(foreign, absent)
        assertEquals(99, payload(call("get_run_details", """{"runId":99}""", MEMBER_B)).at("/run/runId").intValue())
        assertEquals(
            "RUN_NOT_FOUND",
            errorCode(call("compare_runs", """{"groupA":{"runIds":[41,99]},"groupB":{"runIds":[41]}}""")),
        )

        val withdrawn = server.getBean(AtomicBoolean::class.java)
        withdrawn.set(true)
        try {
            val response = postMcp(server, requestBody("tools/call", """{"name":"get_run_details","arguments":{"runId":41}}"""), MEMBER_A)
            assertEquals(401, response.statusCode())
            assertEquals(77, payload(call("get_run_details", """{"runId":77}""", MEMBER_A_ALL_SOURCES)).at("/run/runId").intValue())
            assertEquals(99, payload(call("get_run_details", """{"runId":99}""", MEMBER_B)).at("/run/runId").intValue())
        } finally {
            withdrawn.set(false)
        }
    }

    private fun call(name: String, arguments: String, token: String = MEMBER_A): JsonNode =
        request("tools/call", """{"name":"$name","arguments":$arguments}""", token)

    private fun request(method: String, params: String = "{}", token: String = MEMBER_A): JsonNode {
        val response = postMcp(server, requestBody(method, params), token)
        assertEquals(200, response.statusCode())
        val message = mapper.readTree(response.body())
        assertTrue(message.has("result"), message.toString())
        return message.path("result")
    }

    private fun requestBody(method: String, params: String): String =
        """{"jsonrpc":"2.0","id":1,"method":"$method","params":$params}"""

    private fun errorCode(result: JsonNode): String {
        assertTrue(result.path("isError").booleanValue(), result.toString())
        assertFalse(result.has("structuredContent"))
        return mapper.readTree(result.at("/content/0/text").textValue()).path("code").textValue()
    }

    private fun payload(result: JsonNode): JsonNode {
        assertFalse(result.path("isError").booleanValue(), result.toString())
        val data = result.path("structuredContent")
        assertTrue(data.isObject, result.toString())
        assertEquals(data, mapper.readTree(result.at("/content/0/text").textValue()))
        assertFalse(data.path("coverage").asText().isBlank())
        assertEquals("s/km", data.at("/units/pace").textValue())
        return data
    }

    @Configuration(proxyBeanMethods = false)
    @ComponentScan("com.example.running.mcp.tools")
    class TestBeans {
        private val rows = mapOf(
            7L to listOf(
                run(45, "2026-03-08T03:00Z", 1000, 330),
                run(40, "2026-02-06T16:00Z", 10000, 3600),
                run(39, "2026-02-06T03:00Z", 9999, 3600),
                run(78, "2026-01-04T16:00Z", 1500, 450, source = RunningRecordSource.WEAR_OS),
                run(41, "2026-01-04T16:00Z", 2360, 708),
                run(44, "2026-01-05T16:00Z", 2000, 720, source = RunningRecordSource.GARMIN),
                run(43, "2026-01-03T03:00Z", 3000, 1200, heartRateBpm = 0, source = RunningRecordSource.HEALTH),
                run(42, "2026-01-03T02:00Z", 1000, 300),
                run(77, "2026-01-03T01:00Z", 2360, 708, source = RunningRecordSource.APPLE_WATCH),
                run(79, "2026-01-02T01:00Z", 999, 300, source = RunningRecordSource.APPLE_WATCH),
            ),
            8L to listOf(run(99, "2026-01-03T04:00Z", 20000, 12000)),
        )

        @Bean
        fun withdrawn() = AtomicBoolean(false)

        @Bean
        fun toolsVerifier(withdrawn: AtomicBoolean): McpTokenVerifier = McpTokenVerifier { token ->
            when {
                token == "run-member-a" && !withdrawn.get() -> access(7)
                token == "run-all-sources" ->
                    McpAuthorization.Granted(McpAccess(7, RunningRecordSource.entries.toSet()))
                token == "run-member-b" -> access(8)
                token == "run-no-sources" -> McpAuthorization.Granted(McpAccess(7, emptySet()))
                else -> McpAuthorization.InvalidToken
            }
        }

        private fun access(memberId: Long): McpAuthorization =
            McpAuthorization.Granted(McpAccess(memberId, setOf(RunningRecordSource.LIVE)))

        @Bean
        fun analysis(): RunningAnalysisService {
            val records = mock(RunningRecordRepository::class.java) { call ->
                check(call.method.name == "findAnalysisRows")
                val sources = call.getArgument<Set<RunningRecordSource>>(1)
                val filter = call.getArgument<RunAnalysisFilter?>(3)
                val position = call.getArgument<RunAnalysisPosition?>(4)
                val ids = call.getArgument<Set<Long>?>(5)
                if (ids == setOf(666L)) throw IllegalStateException("private-marker")
                rows[call.getArgument<Long>(0)].orEmpty().filter { row ->
                    row.source in sources && (ids == null || row.runId in ids) && matches(row, filter) &&
                        (position == null || row.startedAt < position.startedAt ||
                            row.startedAt == position.startedAt && row.runId < position.runId)
                }.sortedWith(compareByDescending<RunAnalysisRow> { it.startedAt }.thenByDescending { it.runId })
                    .take(call.getArgument<Int>(2))
            }
            val items = mock(RunningRecordItemQueryRepository::class.java) { call ->
                check(call.method.name == "findAnalysisItems")
                val runId = call.getArgument<Long>(2)
                val sources = call.getArgument<Set<RunningRecordSource>>(1)
                check(rows[call.getArgument<Long>(0)].orEmpty().any { it.runId == runId && it.source in sources })
                when (runId) {
                    41L, 77L -> listOf(RunAnalysisItem(1180, 354, 150, 160, 0), RunAnalysisItem(1180, 354, 0, 0, 1))
                    45L -> listOf(RunAnalysisItem(1000, 300, 150, 160, 0), RunAnalysisItem(0, 30, 0, 0, 1))
                    else -> emptyList<RunAnalysisItem>()
                }
            }
            return RunningAnalysisService(records, items)
        }

        private fun matches(row: RunAnalysisRow, filter: RunAnalysisFilter?): Boolean {
            if (filter == null) return true
            val date = row.startedAt.atZoneSameInstant(filter.timeZone).toLocalDate()
            return date >= filter.from && date < filter.toExclusive
        }

        private fun run(
            id: Long,
            startedAt: String,
            meters: Int,
            seconds: Long,
            heartRateBpm: Short = 150,
            source: RunningRecordSource = RunningRecordSource.LIVE,
        ) = RunAnalysisRow(
            id, OffsetDateTime.parse(startedAt), meters, seconds, heartRateBpm, 160,
            source, RunningRecordingMethod.RECORDED, null,
        )
    }

    private companion object {
        const val MEMBER_A = "Bearer run-member-a"
        const val MEMBER_A_ALL_SOURCES = "Bearer run-all-sources"
        const val MEMBER_B = "Bearer run-member-b"
    }
}

package com.example.running.mcp.tools

import com.example.running.domain.running.enums.RunningRecordingMethod
import com.example.running.domain.running.service.RunningAnalysisService.Companion.DEFAULT_PAGE_SIZE
import com.example.running.domain.running.service.RunningAnalysisService.Companion.MAX_COMPARISON_IDS
import com.example.running.domain.running.service.RunningAnalysisService.Companion.MAX_CURSOR_LENGTH
import com.example.running.domain.running.service.RunningAnalysisService.Companion.MAX_FILTER_DAYS
import com.example.running.domain.running.service.RunningAnalysisService.Companion.MAX_PAGE_SIZE
import com.example.running.domain.running.service.RunningAnalysisService.Companion.supportedSources
import com.example.running.domain.running.service.dto.RunComparisonUnavailable
import com.example.running.domain.running.service.dto.RunSplitQuality
import com.example.running.domain.running.service.dto.RunTrendInterval

internal typealias ToolSchema = Map<String, Any>

internal object RunningToolSchemas {
    private val integer = type("integer")
    private val number = type("number")
    private val string = type("string")
    private val boolean = type("boolean")
    private val nonnegativeInteger = integer + ("minimum" to 0)
    private val distanceBound = nonnegativeInteger + ("maximum" to Int.MAX_VALUE)
    private val nonnegativeNumber = number + ("minimum" to 0)
    private val nullableInteger = nullableType("integer")
    private val nullableNumber = nullableType("number")
    private val id = integer + mapOf("minimum" to 1, "maximum" to Long.MAX_VALUE)
    private val date = string + mapOf("format" to "date", "pattern" to "^[0-9]{4}-[0-9]{2}-[0-9]{2}$")
    private val bpm = integer + mapOf("minimum" to 1, "maximum" to 255)
    private val sourceNames = supportedSources.map { it.name }.sorted()
    private val methodNames = RunningRecordingMethod.entries.map { it.name }
    private val interval = names(RunTrendInterval.entries.map { it.name.lowercase() })

    private val filterFields = mapOf(
        "from" to (date + ("description" to "First local start date, inclusive.")),
        "toExclusive" to (date + ("description" to "End date, exclusive. At most $MAX_FILTER_DAYS local days.")),
        "timeZone" to (string + ("description" to "IANA time zone, such as Asia/Seoul.")),
        "minDistanceMeters" to distanceBound,
        "maxDistanceMeters" to distanceBound,
        "minPaceSecPerKm" to nonnegativeNumber,
        "maxPaceSecPerKm" to nonnegativeNumber,
        "minHeartRateBpm" to bpm,
        "maxHeartRateBpm" to bpm,
        "sources" to enumArray(sourceNames),
        "recordingMethods" to enumArray(methodNames),
        "shoeId" to (id + ("description" to "An owned shoe ID from a run result.")),
    )
    private val filterRequired = listOf("from", "toExclusive", "timeZone")
    val filter = obj(filterFields, filterRequired)
    val comparisonGroup = obj(
        mapOf(
            "runIds" to (array(id) + mapOf(
                "minItems" to 1,
                "maxItems" to MAX_COMPARISON_IDS,
                "description" to "Accessible run IDs. Repeated IDs count once within a group.",
            )),
            "filter" to filter,
        ),
        required = emptyList(),
    ) + ("oneOf" to listOf(mapOf("required" to listOf("runIds")), mapOf("required" to listOf("filter"))))

    val searchInput = obj(
        filterFields + mapOf(
            "limit" to (integer + mapOf("minimum" to 1, "maximum" to MAX_PAGE_SIZE, "default" to DEFAULT_PAGE_SIZE)),
            "cursor" to (string + mapOf(
                "minLength" to 1,
                "maxLength" to MAX_CURSOR_LENGTH,
                "description" to "The prior page's opaque nextCursor. Reuse the same filters.",
            )),
        ),
        filterRequired,
    )
    val detailsInput = obj(mapOf("runId" to id))
    val compareInput = obj(mapOf("groupA" to comparisonGroup, "groupB" to comparisonGroup))
    val trendsInput = obj(filterFields + ("interval" to interval), filterRequired + "interval")

    private val run = obj(mapOf(
        "runId" to id,
        "startDateTime" to (string + ("format" to "date-time")),
        "distanceMeters" to integer,
        "durationSec" to integer,
        "paceSecPerKm" to nullableNumber,
        "heartRateBpm" to nullableInteger,
        "cadenceSpm" to nullableInteger,
        "source" to names(sourceNames),
        "recordingMethod" to names(methodNames),
        "shoeId" to nullableInteger,
    ))
    private val split = obj(mapOf(
        "splitNumber" to integer,
        "distanceMeters" to integer,
        "durationSec" to number,
        "paceSecPerKm" to number,
        "heartRateBpm" to nullableNumber,
        "cadenceSpm" to nullableNumber,
        "isPartial" to boolean,
    ))
    private val totalsFields = mapOf(
        "runCount" to integer,
        "distanceMeters" to integer,
        "durationSec" to integer,
        "paceSecPerKm" to nullableNumber,
        "estimatedHeartRateBpm" to nullableNumber,
    )
    private val comparisonTotals = obj(totalsFields + mapOf(
        "estimatedHeartRateBpm" to (nullableNumber + ("description" to "Activity-time weighted estimate.")),
        "validHeartRateCount" to integer,
        "missingHeartRateCount" to integer,
        "missingCadenceCount" to integer,
    ))
    private val bucket = obj(mapOf(
        "from" to string,
        "toExclusive" to string,
        "coveredFrom" to date,
        "coveredToExclusive" to date,
        "runCount" to integer,
        "activeDayCount" to integer,
        "distanceMeters" to integer,
        "durationSec" to integer,
        "paceSecPerKm" to nullableNumber,
        "isPartial" to boolean,
        "isInProgress" to boolean,
    ))

    val searchOutput = output(mapOf(
        "filter" to filter,
        "pageCount" to integer,
        "runs" to array(run),
        "nextCursor" to nullableType("string"),
    ))
    val detailsOutput = output(mapOf(
        "run" to run,
        "splits" to array(split),
        "splitQuality" to names(RunSplitQuality.entries.map { it.name }),
        "unallocatedDurationSec" to (nonnegativeInteger + ("description" to "Trailing stationary time excluded from complete kilometer splits.")),
    ))
    val compareOutput = output(mapOf(
        "selection" to compareInput,
        "groupA" to comparisonTotals,
        "groupB" to comparisonTotals,
        "delta" to mapOf("anyOf" to listOf(obj(totalsFields), type("null"))),
        "overlapCount" to integer,
        "unavailableReason" to (nullableType("string") + ("enum" to (RunComparisonUnavailable.entries.map { it.name } + null))),
    ))
    val trendsOutput = output(mapOf(
        "filter" to filter,
        "interval" to interval,
        "buckets" to array(bucket),
    ))

    private fun output(fields: Map<String, ToolSchema>) = obj(fields + mapOf(
        "coverage" to string,
        "units" to obj(mapOf("distance" to string, "duration" to string, "pace" to string, "heartRate" to string, "cadence" to string)),
    ))

    private fun obj(fields: Map<String, ToolSchema>, required: List<String> = fields.keys.toList()): ToolSchema = mapOf(
        "type" to "object",
        "properties" to fields,
        "required" to required,
        "additionalProperties" to false,
    )

    private fun type(name: String): ToolSchema = mapOf("type" to name)
    private fun nullableType(name: String): ToolSchema = mapOf("type" to listOf(name, "null"))
    private fun array(item: ToolSchema): ToolSchema = mapOf("type" to "array", "items" to item)
    private fun names(values: List<String>): ToolSchema = string + ("enum" to values)
    private fun enumArray(values: List<String>): ToolSchema = array(names(values)) +
        mapOf("minItems" to 1, "maxItems" to values.size, "uniqueItems" to true)
}

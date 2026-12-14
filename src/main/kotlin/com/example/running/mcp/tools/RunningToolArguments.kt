package com.example.running.mcp.tools

import com.example.running.domain.running.enums.RunningRecordingMethod
import com.example.running.domain.running.service.RunningAnalysisService.Companion.DEFAULT_PAGE_SIZE
import com.example.running.domain.running.service.RunningAnalysisService.Companion.MAX_COMPARISON_IDS
import com.example.running.domain.running.service.RunningAnalysisService.Companion.supportedSources
import com.example.running.domain.running.service.dto.RunAnalysisError.INVALID_ARGUMENT
import com.example.running.domain.running.service.dto.RunAnalysisException
import com.example.running.domain.running.service.dto.RunAnalysisFilter
import com.example.running.domain.running.service.dto.RunComparisonGroup
import com.example.running.domain.running.service.dto.RunTrendInterval
import java.math.BigInteger
import java.time.DateTimeException
import java.time.LocalDate
import java.time.ZoneId

internal class RunningToolArguments(private val values: Map<*, *>, schema: ToolSchema) {
    init {
        val allowedKeys = (schema.getValue("properties") as Map<*, *>).keys
        val requiredKeys = schema.getValue("required") as List<*>
        if (!allowedKeys.containsAll(values.keys) || !values.keys.containsAll(requiredKeys) || values.containsValue(null)) {
            invalidArgument()
        }
    }

    fun filter(): RunAnalysisFilter = RunAnalysisFilter(
        from = localDate("from"),
        toExclusive = localDate("toExclusive"),
        timeZone = parseDateTime { ZoneId.of(string("timeZone")) },
        minDistanceMeters = optionalInteger("minDistanceMeters"),
        maxDistanceMeters = optionalInteger("maxDistanceMeters"),
        minPaceSecPerKm = optionalNumber("minPaceSecPerKm"),
        maxPaceSecPerKm = optionalNumber("maxPaceSecPerKm"),
        minHeartRateBpm = optionalInteger("minHeartRateBpm"),
        maxHeartRateBpm = optionalInteger("maxHeartRateBpm"),
        sources = optionalEnums("sources", supportedSources),
        recordingMethods = optionalEnums("recordingMethods", RunningRecordingMethod.entries),
        shoeId = values["shoeId"]?.let(::strictLong),
    )

    fun limit(): Int = optionalInteger("limit") ?: DEFAULT_PAGE_SIZE
    fun cursor(): String? = values["cursor"]?.let { string("cursor") }
    fun runId(): Long = strictLong(values["runId"])
    fun interval(): RunTrendInterval = RunTrendInterval.entries.firstOrNull { it.name.lowercase() == string("interval") }
        ?: invalidArgument()

    fun group(name: String): RunComparisonGroup {
        val fields = objectValue(name)
        val group = RunningToolArguments(fields, RunningToolSchemas.comparisonGroup)
        return when (fields.keys.singleOrNull()) {
            "runIds" -> {
                val ids = group.array("runIds")
                if (ids.size !in 1..MAX_COMPARISON_IDS) invalidArgument()
                RunComparisonGroup.Ids(ids.map(::strictLong))
            }
            "filter" -> RunComparisonGroup.Filter(
                RunningToolArguments(group.objectValue("filter"), RunningToolSchemas.filter).filter(),
            )
            else -> invalidArgument()
        }
    }

    private fun localDate(name: String): LocalDate {
        val value = string(name)
        if (value.length != 10) invalidArgument()
        return parseDateTime { LocalDate.parse(value) }
    }

    private fun string(name: String): String = values[name] as? String ?: invalidArgument()
    private fun array(name: String): List<*> = values[name] as? List<*> ?: invalidArgument()
    private fun objectValue(name: String): Map<*, *> = values[name] as? Map<*, *> ?: invalidArgument()

    private fun optionalInteger(name: String): Int? = values[name]?.let {
        val value = strictLong(it)
        if (value !in Int.MIN_VALUE..Int.MAX_VALUE) invalidArgument()
        value.toInt()
    }

    private fun optionalNumber(name: String): Double? = values[name]?.let {
        (it as? Number)?.toDouble()?.takeIf(Double::isFinite) ?: invalidArgument()
    }

    private fun <T : Enum<T>> optionalEnums(name: String, options: Collection<T>): Set<T>? {
        if (name !in values) return null
        val items = array(name)
        if (items.size !in 1..options.size) invalidArgument()
        val parsed = items.map { item -> options.firstOrNull { it.name == item } ?: invalidArgument() }.toSet()
        if (parsed.size != items.size) invalidArgument()
        return parsed
    }

    private fun strictLong(value: Any?): Long = when (value) {
        is Int -> value.toLong()
        is Long -> value
        is BigInteger -> if (value.bitLength() < Long.SIZE_BITS) value.toLong() else invalidArgument()
        else -> invalidArgument()
    }

    private fun <T> parseDateTime(parse: () -> T): T = try {
        parse()
    } catch (_: DateTimeException) {
        invalidArgument()
    }

    private fun invalidArgument(): Nothing = throw RunAnalysisException(INVALID_ARGUMENT)
}

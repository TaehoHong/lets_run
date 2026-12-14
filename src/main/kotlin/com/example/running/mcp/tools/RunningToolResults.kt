package com.example.running.mcp.tools

import com.example.running.domain.running.service.dto.RunAnalysisFilter
import com.example.running.domain.running.service.dto.RunAnalysisTotals
import com.example.running.domain.running.service.dto.RunComparisonDelta
import com.example.running.domain.running.service.dto.RunComparisonGroup
import com.example.running.domain.running.service.dto.RunComparisonResult
import com.example.running.domain.running.service.dto.RunDetailsResult
import com.example.running.domain.running.service.dto.RunKilometerSplit
import com.example.running.domain.running.service.dto.RunSearchResult
import com.example.running.domain.running.service.dto.RunSummary
import com.example.running.domain.running.service.dto.RunTrendBucket
import com.example.running.domain.running.service.dto.RunTrendInterval
import com.example.running.domain.running.service.dto.RunTrendsResult
import java.time.format.DateTimeFormatter.ISO_INSTANT

internal fun RunSearchResult.toToolResult(filter: RunAnalysisFilter) = mapOf(
    "filter" to filter.toToolValue(),
    "pageCount" to runs.size,
    "runs" to runs.map { it.toToolValue() },
    "nextCursor" to nextCursor,
)

internal fun RunDetailsResult.toToolResult() = mapOf(
    "run" to run.toToolValue(),
    "splits" to splits.map { it.toToolValue() },
    "splitQuality" to splitQuality.name,
    "unallocatedDurationSec" to unallocatedDurationSec,
)

internal fun RunComparisonResult.toToolResult(selectionA: RunComparisonGroup, selectionB: RunComparisonGroup) = mapOf(
    "selection" to mapOf("groupA" to selectionA.toToolValue(), "groupB" to selectionB.toToolValue()),
    "groupA" to groupA.toToolValue(),
    "groupB" to groupB.toToolValue(),
    "delta" to delta?.toToolValue(),
    "overlapCount" to overlapCount,
    "unavailableReason" to unavailableReason?.name,
)

internal fun RunTrendsResult.toToolResult(filter: RunAnalysisFilter, interval: RunTrendInterval) = mapOf(
    "filter" to filter.toToolValue(),
    "interval" to interval.name.lowercase(),
    "buckets" to buckets.map { it.toToolValue() },
)

private fun RunAnalysisFilter.toToolValue(): Map<String, Any> = buildMap {
    put("from", from.toString())
    put("toExclusive", toExclusive.toString())
    put("timeZone", timeZone.id)
    minDistanceMeters?.let { put("minDistanceMeters", it) }
    maxDistanceMeters?.let { put("maxDistanceMeters", it) }
    minPaceSecPerKm?.let { put("minPaceSecPerKm", it) }
    maxPaceSecPerKm?.let { put("maxPaceSecPerKm", it) }
    minHeartRateBpm?.let { put("minHeartRateBpm", it) }
    maxHeartRateBpm?.let { put("maxHeartRateBpm", it) }
    sources?.let { put("sources", it.map { source -> source.name }.sorted()) }
    recordingMethods?.let { put("recordingMethods", it.map { method -> method.name }.sorted()) }
    shoeId?.let { put("shoeId", it) }
}

private fun RunComparisonGroup.toToolValue(): Map<String, Any> = when (this) {
    is RunComparisonGroup.Ids -> mapOf("runIds" to runIds.distinct())
    is RunComparisonGroup.Filter -> mapOf("filter" to filter.toToolValue())
}

private fun RunSummary.toToolValue() = mapOf(
    "runId" to runId,
    "startDateTime" to ISO_INSTANT.format(startDateTime.toInstant()),
    "distanceMeters" to distanceMeters,
    "durationSec" to durationSec,
    "paceSecPerKm" to paceSecPerKm,
    "heartRateBpm" to heartRateBpm,
    "cadenceSpm" to cadenceSpm,
    "source" to source.name,
    "recordingMethod" to recordingMethod.name,
    "shoeId" to shoeId,
)

private fun RunKilometerSplit.toToolValue() = mapOf(
    "splitNumber" to splitNumber,
    "distanceMeters" to distanceMeters,
    "durationSec" to durationSec,
    "paceSecPerKm" to paceSecPerKm,
    "heartRateBpm" to heartRateBpm,
    "cadenceSpm" to cadenceSpm,
    "isPartial" to isPartial,
)

private fun RunAnalysisTotals.toToolValue() = mapOf(
    "runCount" to runCount,
    "distanceMeters" to distanceMeters,
    "durationSec" to durationSec,
    "paceSecPerKm" to paceSecPerKm,
    "estimatedHeartRateBpm" to estimatedHeartRateBpm,
    "validHeartRateCount" to validHeartRateCount,
    "missingHeartRateCount" to missingHeartRateCount,
    "missingCadenceCount" to missingCadenceCount,
)

private fun RunComparisonDelta.toToolValue() = mapOf(
    "runCount" to runCount,
    "distanceMeters" to distanceMeters,
    "durationSec" to durationSec,
    "paceSecPerKm" to paceSecPerKm,
    "estimatedHeartRateBpm" to estimatedHeartRateBpm,
)

private fun RunTrendBucket.toToolValue() = mapOf(
    "from" to from.toString(),
    "toExclusive" to toExclusive.toString(),
    "coveredFrom" to coveredFrom.toString(),
    "coveredToExclusive" to coveredToExclusive.toString(),
    "runCount" to runCount,
    "activeDayCount" to activeDayCount,
    "distanceMeters" to distanceMeters,
    "durationSec" to durationSec,
    "paceSecPerKm" to paceSecPerKm,
    "isPartial" to isPartial,
    "isInProgress" to isInProgress,
)

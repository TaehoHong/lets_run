package com.example.running.domain.running.service.dto

import com.example.running.domain.running.enums.RunningRecordSource
import com.example.running.domain.running.enums.RunningRecordingMethod
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneId

data class RunAnalysisFilter(
    val from: LocalDate,
    val toExclusive: LocalDate,
    val timeZone: ZoneId,
    val minDistanceMeters: Int? = null,
    val maxDistanceMeters: Int? = null,
    val minPaceSecPerKm: Double? = null,
    val maxPaceSecPerKm: Double? = null,
    val minHeartRateBpm: Int? = null,
    val maxHeartRateBpm: Int? = null,
    val sources: Set<RunningRecordSource>? = null,
    val recordingMethods: Set<RunningRecordingMethod>? = null,
    val shoeId: Long? = null,
)

sealed interface RunComparisonGroup {
    data class Ids(val runIds: List<Long>) : RunComparisonGroup
    data class Filter(val filter: RunAnalysisFilter) : RunComparisonGroup
}

enum class RunTrendInterval { DAY, WEEK, MONTH }

enum class RunAnalysisError { INVALID_ARGUMENT, RUN_NOT_FOUND, LIMIT_EXCEEDED }

class RunAnalysisException(val code: RunAnalysisError) : RuntimeException(code.name)

data class RunSummary(
    val runId: Long,
    val startDateTime: OffsetDateTime,
    val distanceMeters: Int,
    val durationSec: Long,
    val paceSecPerKm: Double?,
    val heartRateBpm: Int?,
    val cadenceSpm: Int?,
    val source: RunningRecordSource,
    val recordingMethod: RunningRecordingMethod,
    val shoeId: Long?,
)

data class RunSearchResult(val runs: List<RunSummary>, val nextCursor: String?)

enum class RunSplitQuality { COMPLETE, NO_SEGMENTS, SUMMARY_ONLY, TOTAL_MISMATCH, TRAILING_STATIONARY }

data class RunKilometerSplit(
    val splitNumber: Int,
    val distanceMeters: Int,
    val durationSec: Double,
    val paceSecPerKm: Double,
    val heartRateBpm: Double?,
    val cadenceSpm: Double?,
    val isPartial: Boolean,
)

data class RunDetailsResult(
    val run: RunSummary,
    val splits: List<RunKilometerSplit>,
    val splitQuality: RunSplitQuality,
    val unallocatedDurationSec: Long = 0,
)

data class RunAnalysisTotals(
    val runCount: Int,
    val distanceMeters: Long,
    val durationSec: Long,
    val paceSecPerKm: Double?,
    val estimatedHeartRateBpm: Double?,
    val validHeartRateCount: Int,
    val missingHeartRateCount: Int,
    val missingCadenceCount: Int,
)

data class RunComparisonDelta(
    val runCount: Int,
    val distanceMeters: Long,
    val durationSec: Long,
    val paceSecPerKm: Double?,
    val estimatedHeartRateBpm: Double?,
)

enum class RunComparisonUnavailable { EMPTY_GROUP }

data class RunComparisonResult(
    val groupA: RunAnalysisTotals,
    val groupB: RunAnalysisTotals,
    val delta: RunComparisonDelta?,
    val overlapCount: Int,
    val unavailableReason: RunComparisonUnavailable?,
)

data class RunTrendBucket(
    val from: LocalDate,
    val toExclusive: LocalDate,
    val runCount: Int,
    val activeDayCount: Int,
    val distanceMeters: Long,
    val durationSec: Long,
    val paceSecPerKm: Double?,
    val isPartial: Boolean,
    val isInProgress: Boolean,
    val coveredFrom: LocalDate = from,
    val coveredToExclusive: LocalDate = toExclusive,
)

data class RunTrendsResult(val buckets: List<RunTrendBucket>)

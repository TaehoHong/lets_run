package com.example.running.domain.running.service

import com.example.running.domain.running.enums.RunningRecordSource
import com.example.running.domain.running.repository.RunAnalysisPosition
import com.example.running.domain.running.repository.RunAnalysisRow
import com.example.running.domain.running.repository.RunningRecordItemQueryRepository
import com.example.running.domain.running.repository.RunningRecordRepository
import com.example.running.domain.running.repository.analysisSources
import com.example.running.domain.running.service.dto.METERS_PER_KILOMETER
import com.example.running.domain.running.service.dto.RunAnalysisError.INVALID_ARGUMENT
import com.example.running.domain.running.service.dto.RunAnalysisError.LIMIT_EXCEEDED
import com.example.running.domain.running.service.dto.RunAnalysisError.RUN_NOT_FOUND
import com.example.running.domain.running.service.dto.RunAnalysisException
import com.example.running.domain.running.service.dto.RunAnalysisFilter
import com.example.running.domain.running.service.dto.RunAnalysisTotals
import com.example.running.domain.running.service.dto.RunComparisonDelta
import com.example.running.domain.running.service.dto.RunComparisonGroup
import com.example.running.domain.running.service.dto.RunComparisonResult
import com.example.running.domain.running.service.dto.RunComparisonUnavailable.EMPTY_GROUP
import com.example.running.domain.running.service.dto.RunDetailsResult
import com.example.running.domain.running.service.dto.RunSearchResult
import com.example.running.domain.running.service.dto.RunSplitQuality
import com.example.running.domain.running.service.dto.RunSummary
import com.example.running.domain.running.service.dto.RunTrendBucket
import com.example.running.domain.running.service.dto.RunTrendInterval
import com.example.running.domain.running.service.dto.RunTrendsResult
import com.example.running.domain.running.service.dto.runningPace
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional
import java.time.DayOfWeek.MONDAY
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.temporal.ChronoUnit.DAYS
import java.time.temporal.TemporalAdjusters.previousOrSame

@Service
@Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ, timeout = 5)
class RunningAnalysisService(
    private val records: RunningRecordRepository,
    private val items: RunningRecordItemQueryRepository,
) {
    private val cursors = RunAnalysisCursor()

    fun searchRuns(
        memberId: Long,
        allowedSources: Set<RunningRecordSource>,
        filter: RunAnalysisFilter,
        limit: Int = DEFAULT_PAGE_SIZE,
        cursor: String? = null,
    ): RunSearchResult {
        validateFilter(filter)
        invalidUnless(limit in 1..MAX_PAGE_SIZE && (cursor == null || cursor.length in 1..MAX_CURSOR_LENGTH))
        val scope = allowedSources.intersect(analysisSources)
        val cursorScope = cursors.scope(memberId, scope, filter)
        val after = cursor?.let { cursors.decode(it, cursorScope) }
        val rows = records.findAnalysisRows(memberId, scope, limit + 1, filter, after)
        val page = rows.take(limit)
        val nextCursor = if (rows.size > limit) {
            val anchor = page.last()
            cursors.encode(RunAnalysisPosition(anchor.startedAt, anchor.runId), cursorScope)
        } else null
        return RunSearchResult(page.map { it.summary() }, nextCursor)
    }

    fun getRunDetails(memberId: Long, allowedSources: Set<RunningRecordSource>, runId: Long): RunDetailsResult {
        invalidUnless(runId > 0)
        val scope = allowedSources.intersect(analysisSources)
        val row = records.findAnalysisRows(memberId, scope, limit = 1, ids = setOf(runId)).firstOrNull()
            ?: throw RunAnalysisException(RUN_NOT_FOUND)
        val summary = row.summary()
        val segments = items.findAnalysisItems(memberId, scope, runId, MAX_SEGMENTS + 1)
        if (segments.size > MAX_SEGMENTS) throw RunAnalysisException(LIMIT_EXCEEDED)
        if (segments.isEmpty()) return RunDetailsResult(summary, emptyList(), RunSplitQuality.NO_SEGMENTS)
        if (segments.sumOf { it.distanceMeters.toLong() } != row.distanceMeters.toLong() ||
            segments.sumOf { it.durationSec } != row.durationSec ||
            segments.any { it.distanceMeters < 0 || it.durationSec < 0 || (it.distanceMeters > 0 && it.durationSec == 0L) } ||
            segments.zipWithNext().any { (first, second) -> first.orderIndex >= second.orderIndex }
        ) return RunDetailsResult(summary, emptyList(), RunSplitQuality.TOTAL_MISMATCH)

        if (segments.size == 1 && row.distanceMeters > METERS_PER_KILOMETER) {
            return RunDetailsResult(summary, emptyList(), RunSplitQuality.SUMMARY_ONLY)
        }
        if (row.distanceMeters > MAX_SPLITS * METERS_PER_KILOMETER) throw RunAnalysisException(LIMIT_EXCEEDED)

        val trailingStationary = if (row.distanceMeters % METERS_PER_KILOMETER == 0) {
            segments.takeLastWhile { it.distanceMeters == 0 }.sumOf { it.durationSec }
        } else 0L
        val quality = if (trailingStationary > 0) RunSplitQuality.TRAILING_STATIONARY else RunSplitQuality.COMPLETE
        return RunDetailsResult(summary, buildKilometerSplits(segments), quality, trailingStationary)
    }

    fun compareRuns(
        memberId: Long,
        allowedSources: Set<RunningRecordSource>,
        groupA: RunComparisonGroup,
        groupB: RunComparisonGroup,
    ): RunComparisonResult {
        val scope = allowedSources.intersect(analysisSources)
        val rowsA = groupRows(memberId, scope, groupA)
        val rowsB = groupRows(memberId, scope, groupB)
        val a = totals(rowsA)
        val b = totals(rowsB)
        val overlap = rowsA.mapTo(mutableSetOf()) { it.runId }.intersect(rowsB.map { it.runId }).size
        if (rowsA.isEmpty() || rowsB.isEmpty()) return RunComparisonResult(a, b, null, overlap, EMPTY_GROUP)

        val delta = RunComparisonDelta(
            b.runCount - a.runCount, b.distanceMeters - a.distanceMeters, b.durationSec - a.durationSec,
            difference(a.paceSecPerKm, b.paceSecPerKm), difference(a.estimatedHeartRateBpm, b.estimatedHeartRateBpm),
        )
        return RunComparisonResult(a, b, delta, overlap, null)
    }

    fun getRunningTrends(
        memberId: Long,
        allowedSources: Set<RunningRecordSource>,
        filter: RunAnalysisFilter,
        interval: RunTrendInterval,
    ): RunTrendsResult {
        validateFilter(filter)
        val zone = filter.timeZone
        val today = LocalDate.now(zone)
        val byBucket = filteredRows(memberId, allowedSources.intersect(analysisSources), filter)
            .groupBy { bucketStart(it.startedAt.atZoneSameInstant(zone).toLocalDate(), interval) }
        val buckets = buildList {
            var from = bucketStart(filter.from, interval)
            while (from < filter.toExclusive) {
                val to = nextBucket(from, interval)
                val coveredFrom = maxOf(from, filter.from)
                val coveredTo = minOf(to, filter.toExclusive)
                val rows = byBucket[from].orEmpty()
                val distance = rows.sumOf { it.distanceMeters.toLong() }
                val duration = rows.sumOf { it.durationSec }
                val activeDays = rows.mapTo(mutableSetOf()) { it.startedAt.atZoneSameInstant(zone).toLocalDate() }.size
                add(RunTrendBucket(
                    from, to, rows.size, activeDays, distance, duration, pace(duration, distance),
                    coveredFrom != from || coveredTo != to, today >= coveredFrom && today < coveredTo,
                    coveredFrom, coveredTo,
                ))
                from = to
            }
        }
        return RunTrendsResult(buckets)
    }

    private fun groupRows(memberId: Long, sources: Set<RunningRecordSource>, group: RunComparisonGroup) = when (group) {
        is RunComparisonGroup.Ids -> {
            invalidUnless(group.runIds.size in 1..MAX_COMPARISON_IDS && group.runIds.all { it > 0 })
            val ids = group.runIds.toSet()
            val rows = records.findAnalysisRows(memberId, sources, ids.size, ids = ids)
            if (rows.size != ids.size) throw RunAnalysisException(RUN_NOT_FOUND)
            rows
        }
        is RunComparisonGroup.Filter -> {
            validateFilter(group.filter)
            filteredRows(memberId, sources, group.filter)
        }
    }

    private fun filteredRows(memberId: Long, sources: Set<RunningRecordSource>, filter: RunAnalysisFilter): List<RunAnalysisRow> {
        val rows = records.findAnalysisRows(memberId, sources, MAX_MATCHES + 1, filter)
        if (rows.size > MAX_MATCHES) throw RunAnalysisException(LIMIT_EXCEEDED)
        return rows
    }

    private fun validateFilter(filter: RunAnalysisFilter) {
        invalidUnless(filter.timeZone.id in IANA_ZONES && DAYS.between(filter.from, filter.toExclusive) in 1..MAX_FILTER_DAYS)
        invalidUnless(filter.from.year in 1000..9999 && filter.toExclusive.year in 1000..9999)
        invalidUnless(filter.from.atStartOfDay(filter.timeZone).withZoneSameInstant(ZoneOffset.UTC).year in 1000..9999)
        invalidUnless(filter.toExclusive.atStartOfDay(filter.timeZone).withZoneSameInstant(ZoneOffset.UTC).year in 1000..9999)
        invalidUnless(validRange(filter.minDistanceMeters, filter.maxDistanceMeters) { it >= 0 })
        invalidUnless(validRange(filter.minPaceSecPerKm, filter.maxPaceSecPerKm) { it in 0.0..MAX_PACE })
        invalidUnless(validRange(filter.minHeartRateBpm, filter.maxHeartRateBpm) { it in 1..255 })
        invalidUnless(filter.sources?.isNotEmpty() != false && filter.recordingMethods?.isNotEmpty() != false)
        invalidUnless(filter.shoeId == null || filter.shoeId > 0)
    }

    private fun RunAnalysisRow.summary() = RunSummary(
        runId, startedAt.withOffsetSameInstant(ZoneOffset.UTC), distanceMeters, durationSec,
        pace(durationSec, distanceMeters.toLong()), heartRateBpm.toInt().takeIf { it > 0 },
        cadenceSpm.toInt().takeIf { it > 0 }, source, recordingMethod, shoeId,
    )

    private fun totals(rows: List<RunAnalysisRow>): RunAnalysisTotals {
        val distance = rows.sumOf { it.distanceMeters.toLong() }
        val duration = rows.sumOf { it.durationSec }
        val measured = rows.filter { it.heartRateBpm > 0 && it.durationSec > 0 }
        val heartRateDuration = measured.sumOf { it.durationSec }
        val heartRate = if (heartRateDuration > 0) {
            measured.sumOf { it.heartRateBpm.toDouble() * it.durationSec } / heartRateDuration
        } else null
        return RunAnalysisTotals(
            rows.size, distance, duration, pace(duration, distance), heartRate,
            measured.size, rows.size - measured.size, rows.count { it.cadenceSpm <= 0 },
        )
    }

    private fun pace(seconds: Long, distance: Long) = runningPace(seconds.toDouble(), distance, METERS_PER_KILOMETER)

    private fun difference(a: Double?, b: Double?): Double? = if (a != null && b != null) b - a else null

    private fun bucketStart(date: LocalDate, interval: RunTrendInterval): LocalDate = when (interval) {
        RunTrendInterval.DAY -> date
        RunTrendInterval.WEEK -> date.with(previousOrSame(MONDAY))
        RunTrendInterval.MONTH -> date.withDayOfMonth(1)
    }

    private fun nextBucket(date: LocalDate, interval: RunTrendInterval): LocalDate = when (interval) {
        RunTrendInterval.DAY -> date.plusDays(1)
        RunTrendInterval.WEEK -> date.plusWeeks(1)
        RunTrendInterval.MONTH -> date.plusMonths(1)
    }

    private fun invalidUnless(valid: Boolean) {
        if (!valid) throw RunAnalysisException(INVALID_ARGUMENT)
    }

    private fun <T : Comparable<T>> validRange(min: T?, max: T?, valid: (T) -> Boolean): Boolean =
        (min == null || valid(min)) && (max == null || valid(max)) && (min == null || max == null || min <= max)

    companion object {
        val supportedSources: Set<RunningRecordSource> get() = analysisSources

        const val MAX_FILTER_DAYS = 366L
        const val DEFAULT_PAGE_SIZE = 20
        const val MAX_PAGE_SIZE = 50
        const val MAX_COMPARISON_IDS = 100
        const val MAX_CURSOR_LENGTH = 180

        private const val MAX_MATCHES = 10_000
        private const val MAX_SEGMENTS = 10_000
        private const val MAX_SPLITS = 500
        private val MAX_PACE = Long.MAX_VALUE.toDouble() * METERS_PER_KILOMETER
        private val IANA_ZONES = ZoneId.getAvailableZoneIds()
    }
}

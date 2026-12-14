package com.example.running.domain.running.service

import com.example.running.domain.running.enums.RunningRecordSource
import com.example.running.domain.running.enums.RunningRecordSource.APPLE_WATCH
import com.example.running.domain.running.enums.RunningRecordSource.GARMIN
import com.example.running.domain.running.enums.RunningRecordSource.HEALTH
import com.example.running.domain.running.enums.RunningRecordSource.LIVE
import com.example.running.domain.running.enums.RunningRecordSource.WEAR_OS
import com.example.running.domain.running.enums.RunningRecordingMethod.RECORDED
import com.example.running.domain.running.repository.RunAnalysisItem
import com.example.running.domain.running.repository.RunAnalysisPosition
import com.example.running.domain.running.repository.RunAnalysisRow
import com.example.running.domain.running.repository.RunningRecordItemQueryRepository
import com.example.running.domain.running.repository.RunningRecordRepository
import com.example.running.domain.running.service.dto.RunAnalysisError.INVALID_ARGUMENT
import com.example.running.domain.running.service.dto.RunAnalysisError.LIMIT_EXCEEDED
import com.example.running.domain.running.service.dto.RunAnalysisError.RUN_NOT_FOUND
import com.example.running.domain.running.service.dto.RunAnalysisException
import com.example.running.domain.running.service.dto.RunAnalysisFilter
import com.example.running.domain.running.service.dto.RunComparisonGroup
import com.example.running.domain.running.service.dto.RunComparisonUnavailable.EMPTY_GROUP
import com.example.running.domain.running.service.dto.RunSplitQuality
import com.example.running.domain.running.service.dto.RunTrendInterval.WEEK
import org.junit.jupiter.api.Test
import org.mockito.Mockito.mock
import org.mockito.Mockito.verifyNoInteractions
import org.mockito.Mockito.`when`
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneId
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RunningAnalysisServiceTest {
    private val records = mock(RunningRecordRepository::class.java)
    private val items = mock(RunningRecordItemQueryRepository::class.java)
    private val service = RunningAnalysisService(records, items)
    private val start = OffsetDateTime.parse("2024-01-07T15:00:00Z")
    private val filter = RunAnalysisFilter(date("2024-01-01"), date("2024-02-01"), ZoneId.of("Asia/Seoul"))
    private val sources = setOf(LIVE)

    @Test
    fun `cursor keeps equal-time rows and rejects changes in signed scope`() {
        val first = row(2)
        val second = row(1)
        stubRows(listOf(first, second), limit = 2, filter = filter)
        stubRows(listOf(second), limit = 2, filter = filter, after = RunAnalysisPosition(start, 2))

        val page = service.searchRuns(7, sources, filter, limit = 1)
        assertEquals(listOf(2L), page.runs.map { it.runId })
        val cursor = assertNotNull(page.nextCursor)
        val next = service.searchRuns(7, sources, filter, 1, cursor)
        assertEquals(listOf(1L), next.runs.map { it.runId })
        assertNull(next.nextCursor)

        assertEquals(INVALID_ARGUMENT, assertFailsWith<RunAnalysisException> {
            service.searchRuns(8, sources, filter, 1, cursor)
        }.code)
        assertEquals(INVALID_ARGUMENT, assertFailsWith<RunAnalysisException> {
            service.searchRuns(7, sources, filter.copy(from = date("2024-01-02")), 1, cursor)
        }.code)
        assertEquals(INVALID_ARGUMENT, assertFailsWith<RunAnalysisException> {
            service.searchRuns(7, emptySet(), filter, 1, cursor)
        }.code)
        val tampered = (if (cursor.first() == 'A') "B" else "A") + cursor.drop(1)
        assertEquals(INVALID_ARGUMENT, assertFailsWith<RunAnalysisException> {
            service.searchRuns(7, sources, filter, 1, tampered)
        }.code)
    }

    @Test
    fun `all five source grants reach analysis and a cursor cannot cross a partial grant`() {
        val allGrants = setOf(LIVE, HEALTH, GARMIN, APPLE_WATCH, WEAR_OS)
        val allRows = listOf(row(5, source = LIVE), row(4, source = HEALTH), row(3, source = GARMIN),
            row(2, source = APPLE_WATCH), row(1, source = WEAR_OS))
        stubRows(allRows, limit = 6, filter = filter, grants = allGrants)
        stubRows(allRows.take(2), limit = 2, filter = filter, grants = allGrants)
        val partialGrants = setOf(LIVE, GARMIN)
        stubRows(listOf(allRows[0], allRows[2]), limit = 6, filter = filter, grants = partialGrants)

        assertEquals(allGrants, service.searchRuns(7, allGrants, filter, 5).runs.map { it.source }.toSet())
        assertEquals(listOf(LIVE, GARMIN), service.searchRuns(7, partialGrants, filter, 5).runs.map { it.source })
        val fullCursor = assertNotNull(service.searchRuns(7, allGrants, filter, 1).nextCursor)
        assertEquals(INVALID_ARGUMENT, assertFailsWith<RunAnalysisException> {
            service.searchRuns(7, partialGrants, filter, 1, fullCursor)
        }.code)
    }

    @Test
    fun `details apportion a crossing segment and keep the unmeasured remainder`() {
        stubRows(listOf(row(1, distance = 2360, seconds = 708)), limit = 1, ids = setOf(1))
        stubItems(listOf(
            item(600, 180, 0, 140, 160), item(500, 150, 1, 150, 170),
            item(900, 270, 2, 160, 180), item(360, 108, 3),
        ))

        val details = service.getRunDetails(7, sources, 1)
        assertEquals(RunSplitQuality.COMPLETE, details.splitQuality)
        assertEquals(listOf(1000, 1000, 360), details.splits.map { it.distanceMeters })
        assertEquals(listOf(300.0, 300.0, 108.0), details.splits.map { it.durationSec })
        assertEquals(listOf(300.0, 300.0, 300.0), details.splits.map { it.paceSecPerKm })
        assertEquals(listOf(144.0, 159.0, null), details.splits.map { it.heartRateBpm })
        assertEquals(listOf(164.0, 179.0, null), details.splits.map { it.cadenceSpm })
        assertEquals(listOf(false, false, true), details.splits.map { it.isPartial })
    }

    @Test
    fun `stationary time inside a split contributes and trailing time stays explicit`() {
        stubRows(listOf(row(1, distance = 1000, seconds = 330)), limit = 1, ids = setOf(1))
        stubItems(listOf(item(0, 60, 0, 120), item(1000, 240, 1, 150, 180), item(0, 30, 2, 100)))

        val details = service.getRunDetails(7, sources, 1)
        val split = details.splits.single()
        assertEquals(300.0, split.durationSec)
        assertEquals(144.0, split.heartRateBpm)
        assertEquals(180.0, split.cadenceSpm)
        assertEquals(RunSplitQuality.TRAILING_STATIONARY, details.splitQuality)
        assertEquals(30L, details.unallocatedDurationSec)
    }

    @Test
    fun `missing summaries and inconsistent segments never generate split changes`() {
        stubRows(listOf(row(1, distance = 2000, seconds = 600)), limit = 1, ids = setOf(1))
        stubItems(emptyList())
        assertEquals(RunSplitQuality.NO_SEGMENTS, service.getRunDetails(7, sources, 1).splitQuality)
        stubItems(listOf(item(2000, 600, 0, 140)))
        val summary = service.getRunDetails(7, sources, 1)
        assertEquals(RunSplitQuality.SUMMARY_ONLY, summary.splitQuality)
        assertTrue(summary.splits.isEmpty())
        stubItems(listOf(item(1000, 300, 0, 140), item(999, 300, 1, 145)))
        val mismatched = service.getRunDetails(7, sources, 1)
        assertEquals(RunSplitQuality.TOTAL_MISMATCH, mismatched.splitQuality)
        assertTrue(mismatched.splits.isEmpty())
    }

    @Test
    fun `hidden details do not fetch segments and cause an explicit comparison to fail as a whole`() {
        stubRows(emptyList(), limit = 1, ids = setOf(9))
        assertEquals(RUN_NOT_FOUND, assertFailsWith<RunAnalysisException> {
            service.getRunDetails(7, sources, 9)
        }.code)
        verifyNoInteractions(items)

        stubRows(listOf(row(1)), limit = 2, ids = setOf(1, 9))
        assertEquals(RUN_NOT_FOUND, assertFailsWith<RunAnalysisException> {
            service.compareRuns(7, sources, RunComparisonGroup.Ids(listOf(1, 9)), RunComparisonGroup.Filter(filter))
        }.code)
    }

    @Test
    fun `comparison deduplicates IDs and weighs pace by distance and sensed heart rate by time`() {
        stubRows(listOf(row(1, heartRate = 140), row(2, distance = 3000, seconds = 1200)), limit = 2, ids = setOf(1, 2))
        stubRows(listOf(row(3, seconds = 360, heartRate = 150)), limit = 1, ids = setOf(3))

        val actual = service.compareRuns(7, sources, RunComparisonGroup.Ids(listOf(1, 2, 1)), RunComparisonGroup.Ids(listOf(3)))
        assertEquals(2, actual.groupA.runCount)
        assertEquals(4000L, actual.groupA.distanceMeters)
        assertEquals(375.0, actual.groupA.paceSecPerKm)
        assertEquals(140.0, actual.groupA.estimatedHeartRateBpm)
        assertEquals(1, actual.groupA.validHeartRateCount)
        assertEquals(1, actual.groupA.missingHeartRateCount)
        assertEquals(-15.0, actual.delta?.paceSecPerKm)
        assertEquals(10.0, actual.delta?.estimatedHeartRateBpm)
    }

    @Test
    fun `filtered comparison counts beyond page size and empty groups have no delta`() {
        val groupA = (1L..51L).map { row(it) }
        stubRows(groupA, limit = 10_001, filter = filter)
        val emptyFilter = filter.copy(from = date("2024-02-01"), toExclusive = date("2024-03-01"))
        stubRows(emptyList(), limit = 10_001, filter = emptyFilter)

        val actual = service.compareRuns(7, sources, RunComparisonGroup.Filter(filter), RunComparisonGroup.Filter(emptyFilter))
        assertEquals(51, actual.groupA.runCount)
        assertEquals(51_000L, actual.groupA.distanceMeters)
        assertEquals(0, actual.groupB.runCount)
        assertEquals(EMPTY_GROUP, actual.unavailableReason)
        assertNull(actual.delta)
    }

    @Test
    fun `comparison gives a longer sensed run more weight and counts shared IDs once`() {
        val short = row(1, heartRate = 140)
        val long = row(2, distance = 3000, seconds = 1200, heartRate = 160)
        stubRows(listOf(short, long), limit = 2, ids = setOf(1, 2))
        stubRows(listOf(long), limit = 1, ids = setOf(2))

        val actual = service.compareRuns(7, sources, RunComparisonGroup.Ids(listOf(1, 2)), RunComparisonGroup.Ids(listOf(2, 2)))
        assertEquals(156.0, actual.groupA.estimatedHeartRateBpm)
        assertEquals(4.0, actual.delta?.estimatedHeartRateBpm)
        assertEquals(1, actual.overlapCount)
    }

    @Test
    fun `trends use local Monday across year boundary and keep empty or clipped weeks`() {
        val range = filter.copy(from = date("2023-12-31"), toExclusive = date("2024-01-16"))
        stubRows(listOf(
            row(1, timestamp = OffsetDateTime.parse("2023-12-31T14:59:59Z")),
            row(2, timestamp = OffsetDateTime.parse("2023-12-31T15:00:00Z")),
            row(3, timestamp = OffsetDateTime.parse("2024-01-01T10:00:00Z")),
        ), limit = 10_001, filter = range)

        val weeks = service.getRunningTrends(7, sources, range, WEEK).buckets
        assertEquals(listOf("2023-12-25", "2024-01-01", "2024-01-08", "2024-01-15"), weeks.map { it.from.toString() })
        assertEquals(listOf(1, 2, 0, 0), weeks.map { it.runCount })
        assertEquals(listOf(1, 1, 0, 0), weeks.map { it.activeDayCount })
        assertEquals(listOf(300.0, 300.0, null, null), weeks.map { it.paceSecPerKm })
        assertEquals(listOf(true, false, false, true), weeks.map { it.isPartial })
        assertEquals(date("2023-12-31"), weeks.first().coveredFrom)
        assertEquals(date("2024-01-16"), weeks.last().coveredToExclusive)
        assertFalse(weeks.any { it.isInProgress })
    }

    @Test
    fun `oversized aggregate errors instead of reporting the prefix as a total`() {
        stubRows(List(10_001) { row(it.toLong() + 1) }, limit = 10_001, filter = filter)
        assertEquals(LIMIT_EXCEEDED, assertFailsWith<RunAnalysisException> {
            service.getRunningTrends(7, sources, filter, WEEK)
        }.code)
    }

    private fun stubRows(
        rows: List<RunAnalysisRow>,
        limit: Int,
        filter: RunAnalysisFilter? = null,
        after: RunAnalysisPosition? = null,
        ids: Set<Long>? = null,
        grants: Set<RunningRecordSource> = sources,
    ) {
        `when`(records.findAnalysisRows(7, grants, limit, filter, after, ids)).thenReturn(rows)
    }

    private fun stubItems(rows: List<RunAnalysisItem>) {
        `when`(items.findAnalysisItems(7, sources, 1, 10_001)).thenReturn(rows)
    }

    private fun row(
        id: Long,
        distance: Int = 1000,
        seconds: Long = 300,
        heartRate: Short = 0,
        timestamp: OffsetDateTime = start,
        source: RunningRecordSource = LIVE,
    ) = RunAnalysisRow(id, timestamp, distance, seconds, heartRate, 0, source, RECORDED, null)

    private fun item(distance: Int, seconds: Long, index: Short, heartRate: Short = 0, cadence: Short = 0) =
        RunAnalysisItem(distance, seconds, heartRate, cadence, index)

    private fun date(value: String) = LocalDate.parse(value)
}

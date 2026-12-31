package com.example.running.domain.running.repository

import com.example.running.domain.running.controller.dto.RunningRecordSearchRequest
import com.example.running.domain.running.entity.QRunningRecord.Companion.runningRecord
import com.example.running.domain.running.entity.RunningRecord
import com.example.running.domain.running.enums.RunningAcceptanceStatus
import com.example.running.domain.running.enums.RunningRecordSource
import com.example.running.domain.running.service.dto.RunAnalysisFilter
import com.example.running.domain.running.service.dto.RunningRecordDto
import com.example.running.domain.shoe.entity.QShoe.Companion.shoe
import com.querydsl.core.BooleanBuilder
import com.querydsl.core.types.Projections
import com.querydsl.jpa.impl.JPAQueryFactory
import jakarta.persistence.LockModeType
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Query
import org.springframework.data.jpa.repository.Lock
import org.springframework.stereotype.Repository
import java.time.OffsetDateTime
import java.time.ZoneOffset

@Repository
interface RunningRecordRepository : JpaRepository<RunningRecord, Long>, QRunningRecordRepository {

    fun findByIdAndUserId(id: Long, userId: Long): RunningRecord?

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select record from RunningRecord record where record.id = :id and record.user.id = :userId")
    fun findOwnedForUpdate(id: Long, userId: Long): RunningRecord?
    fun existsByIdAndUserId(id: Long, userId: Long): Boolean
    fun findByIdAndUserIdAndIsEndTrueAndIsStatisticIncludedTrue(id: Long, userId: Long): RunningRecord?
    fun existsByIdAndUserIdAndIsEndTrueAndIsStatisticIncludedTrue(id: Long, userId: Long): Boolean

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    fun findByUserIdAndSourceAndExternalId(
        userId: Long,
        source: RunningRecordSource,
        externalId: String
    ): RunningRecord?

    fun findFirstByUserIdAndSourceAndEndDatetimeIsNotNullOrderByEndDatetimeDesc(
        userId: Long,
        source: RunningRecordSource
    ): RunningRecord?
}

interface QRunningRecordRepository {
    fun findStatisticRows(
        userId: Long,
        start: OffsetDateTime,
        end: OffsetDateTime
    ): List<RunningStatisticRow>

    fun findAllByCursor(userId: Long, request: RunningRecordSearchRequest): List<RunningRecordDto>
    fun findAnalysisRows(
        memberId: Long,
        sources: Set<RunningRecordSource>,
        limit: Int,
        filter: RunAnalysisFilter? = null,
        after: RunAnalysisPosition? = null,
        ids: Set<Long>? = null,
    ): List<RunAnalysisRow>
    fun sumDistanceByShoeId(shoeId: Long): Long
    fun findOverlapCandidates(userId: Long, start: OffsetDateTime, end: OffsetDateTime): List<RunningRecord>
    fun markPointAwardedIfEligible(userId: Long, runningRecordId: Long): Boolean
    fun sumIncludedDistanceByUserIdAndEndDatetimeBetween(
        userId: Long,
        start: OffsetDateTime,
        end: OffsetDateTime
    ): Long

    fun sumIncludedDistanceByUserIdsAndEndDatetimeBetween(
        userIds: Collection<Long>,
        start: OffsetDateTime,
        end: OffsetDateTime
    ): Map<Long, Long>

    /** Every run that counts toward the league, for goals, streaks and achievements. */
    fun findAcceptedRuns(userId: Long): List<AcceptedRun>
}

data class RunningStatisticRow(
    val startDatetime: OffsetDateTime,
    val distance: Int,
    val durationSec: Long,
)

data class AcceptedRun(
    val endedAt: OffsetDateTime,
    val distance: Int,
    val pointEligible: Boolean,
    val shoeId: Long?,
)

@Repository
class QRunningRecordRepositoryImpl(
    private val queryFactory: JPAQueryFactory
) : QRunningRecordRepository {

    override fun findStatisticRows(
        userId: Long,
        start: OffsetDateTime,
        end: OffsetDateTime
    ): List<RunningStatisticRow> {
        return queryFactory.select(Projections.constructor(
            RunningStatisticRow::class.java, runningRecord.startDatetime, runningRecord.distance, runningRecord.durationSec,
        )).from(runningRecord)
            .where(
                runningRecord.finishedFor(userId),
                runningRecord.startDatetime.between(start, end)
            ).fetch()
    }

    override fun findAllByCursor(userId: Long, request: RunningRecordSearchRequest): List<RunningRecordDto> {
        return queryFactory.select(Projections.constructor(
            RunningRecordDto::class.java, runningRecord.id, runningRecord.distance, runningRecord.durationSec,
            runningRecord.cadence, runningRecord.heartRate, runningRecord.calorie, runningRecord.isUserInput,
            runningRecord.startDatetime, runningRecord.source, runningRecord.sourceAppId, runningRecord.sourceAppName,
            runningRecord.recordingMethod, runningRecord.pointExclusionReason, runningRecord.acceptanceStatus,
            runningRecord.pointEligible, runningRecord.pointAwarded,
        )).from(runningRecord)
            .where(getBooleanBuilder(userId, request.cursor, request))
            .orderBy(runningRecord.id.desc())
            .limit(request.size + 1L)
            .fetch()
    }

    private fun getBooleanBuilder(userId: Long, cursor: Long?, request: RunningRecordSearchRequest): BooleanBuilder {
        val booleanBuilder = BooleanBuilder(runningRecord.finishedFor(userId))

        if (cursor != null) {
            booleanBuilder.and(runningRecord.id.lt(cursor))
        }

        if (request.getStartDateTime() != null) {
            booleanBuilder.and(runningRecord.startDatetime.goe(request.getStartDateTime()))
        }

        if (request.getEndDateTime() != null) {
            booleanBuilder.and(runningRecord.startDatetime.loe(request.getEndDateTime()))
        }

        return booleanBuilder
    }

    override fun findAnalysisRows(
        memberId: Long,
        sources: Set<RunningRecordSource>,
        limit: Int,
        filter: RunAnalysisFilter?,
        after: RunAnalysisPosition?,
        ids: Set<Long>?,
    ): List<RunAnalysisRow> {
        if (sources.none { it in analysisSources } || ids?.isEmpty() == true) return emptyList()

        val method = runningRecord.analysisRecordingMethod()
        val conditions = BooleanBuilder(runningRecord.visibleForAnalysis(memberId, sources))
        ids?.let { conditions.and(runningRecord.id.`in`(it)) }
        after?.let {
            conditions.and(runningRecord.startDatetime.lt(it.startedAt).or(
                runningRecord.startDatetime.eq(it.startedAt).and(runningRecord.id.lt(it.runId)),
            ))
        }
        if (filter != null) {
            val start = filter.from.atStartOfDay(filter.timeZone).withZoneSameInstant(ZoneOffset.UTC).toOffsetDateTime()
            val end = filter.toExclusive.atStartOfDay(filter.timeZone).withZoneSameInstant(ZoneOffset.UTC).toOffsetDateTime()
            conditions.and(runningRecord.startDatetime.goe(start)).and(runningRecord.startDatetime.lt(end))
        }

        return queryFactory.select(Projections.constructor(
            RunAnalysisRow::class.java, runningRecord.id, runningRecord.startDatetime,
            runningRecord.distance, runningRecord.durationSec, runningRecord.heartRate, runningRecord.cadence,
            runningRecord.source, method, shoe.id,
        )).from(runningRecord)
            .leftJoin(runningRecord.shoe, shoe).on(shoe.user.id.eq(memberId))
            .where(conditions)
            .orderBy(runningRecord.startDatetime.desc(), runningRecord.id.desc())
            .limit(limit.toLong())
            .setHint("jakarta.persistence.query.timeout", ANALYSIS_QUERY_TIMEOUT_MS)
            .fetch()
    }

    override fun sumDistanceByShoeId(shoeId: Long): Long {
        return queryFactory.select(runningRecord.distance.sumLong())
            .from(runningRecord)
            .where(
                runningRecord.shoe.id.eq(shoeId),
                runningRecord.isEnd.isTrue,
                runningRecord.isStatisticIncluded.isTrue
            ).fetchOne() ?: 0L
    }

    override fun findOverlapCandidates(userId: Long, start: OffsetDateTime, end: OffsetDateTime): List<RunningRecord> {
        return queryFactory.selectFrom(runningRecord)
            .where(
                runningRecord.user.id.eq(userId),
                runningRecord.isEnd.isTrue,
                runningRecord.acceptanceStatus.eq(RunningAcceptanceStatus.ACCEPTED)
                    .or(runningRecord.acceptanceStatus.eq(RunningAcceptanceStatus.PERSONAL_ONLY)
                        .and(runningRecord.isStatisticIncluded.isTrue)),
                runningRecord.originalStartDatetime.isNotNull,
                runningRecord.originalEndDatetime.isNotNull,
                runningRecord.originalStartDatetime.before(runningRecord.originalEndDatetime),
                runningRecord.originalStartDatetime.before(end),
                runningRecord.originalEndDatetime.after(start)
            )
            .orderBy(runningRecord.id.asc())
            .setLockMode(LockModeType.PESSIMISTIC_WRITE)
            .fetch()
    }

    override fun markPointAwardedIfEligible(userId: Long, runningRecordId: Long): Boolean {
        return queryFactory.update(runningRecord)
            .set(runningRecord.pointAwarded, true)
            .where(
                runningRecord.id.eq(runningRecordId),
                runningRecord.user.id.eq(userId),
                runningRecord.acceptanceStatus.eq(RunningAcceptanceStatus.ACCEPTED),
                runningRecord.pointEligible.isTrue,
                runningRecord.pointAwarded.isFalse
            )
            .execute() > 0
    }

    override fun sumIncludedDistanceByUserIdAndEndDatetimeBetween(
        userId: Long,
        start: OffsetDateTime,
        end: OffsetDateTime
    ): Long {
        return queryFactory.select(runningRecord.leagueDistanceOverride.sumLong())
            .from(runningRecord)
            .where(
                runningRecord.user.id.eq(userId),
                includedInLeague(start, end)
            )
            .fetchOne() ?: 0L
    }

    override fun sumIncludedDistanceByUserIdsAndEndDatetimeBetween(
        userIds: Collection<Long>,
        start: OffsetDateTime,
        end: OffsetDateTime
    ): Map<Long, Long> {
        if (userIds.isEmpty()) return emptyMap()
        val userId = runningRecord.user.id
        val distance = runningRecord.leagueDistanceOverride.sumLong()
        return queryFactory.select(userId, distance)
            .from(runningRecord)
            .where(userId.`in`(userIds), includedInLeague(start, end))
            .groupBy(userId)
            .fetch()
            .associate { row -> checkNotNull(row[userId]) to (row[distance] ?: 0L) }
    }

    override fun findAcceptedRuns(userId: Long): List<AcceptedRun> {
        val endedAt = runningRecord.leagueEndDatetimeOverride
        val distance = runningRecord.leagueDistanceOverride
        val pointEligible = runningRecord.pointEligible
        val shoeId = runningRecord.shoe.id
        return queryFactory.select(endedAt, distance, pointEligible, shoeId)
            .from(runningRecord)
            .where(runningRecord.user.id.eq(userId), acceptedForLeague(), endedAt.isNotNull, distance.gt(0))
            .fetch()
            .map { row -> AcceptedRun(checkNotNull(row[endedAt]), checkNotNull(row[distance]),
                checkNotNull(row[pointEligible]), row[shoeId]) }
    }

    private fun includedInLeague(start: OffsetDateTime, end: OffsetDateTime) =
        acceptedForLeague().and(runningRecord.leagueEndDatetimeOverride.between(start, end))

    private fun acceptedForLeague() =
        runningRecord.acceptanceStatus.eq(RunningAcceptanceStatus.ACCEPTED)
            .and(runningRecord.isEnd.isTrue)
            .and(runningRecord.isStatisticIncluded.isTrue)
}

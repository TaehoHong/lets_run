package com.example.running.domain.running.repository

import com.example.running.domain.running.entity.QRunningRecord
import com.example.running.domain.running.enums.RunningAcceptanceStatus
import com.example.running.domain.running.enums.RunningRecordSource
import com.example.running.domain.running.enums.RunningRecordingMethod
import com.querydsl.core.types.dsl.CaseBuilder
import java.time.OffsetDateTime

internal val analysisSources = setOf(RunningRecordSource.LIVE)

internal const val ANALYSIS_QUERY_TIMEOUT_MS = 3_000

internal fun QRunningRecord.finishedFor(memberId: Long) =
    user.id.eq(memberId).and(isStatisticIncluded.isTrue).and(isEnd.isTrue)

internal fun QRunningRecord.visibleForAnalysis(memberId: Long, sources: Set<RunningRecordSource>) =
    finishedFor(memberId)
        .and(user.isEnabled.isTrue)
        .and(user.isDeleted.isFalse)
        .and(acceptanceStatus.`in`(RunningAcceptanceStatus.ACCEPTED, RunningAcceptanceStatus.PERSONAL_ONLY))
        .and(source.`in`(sources.intersect(analysisSources)))
        .and(importedDatetime.isNull)
        .and(sourceAppId.isNull)
        .and(sourceAppName.isNull)
        .and(externalId.isNull)

internal fun QRunningRecord.analysisRecordingMethod() = CaseBuilder()
    .`when`(recordingMethod.isNotNull).then(recordingMethod)
    .`when`(isUserInput.isTrue).then(RunningRecordingMethod.MANUAL)
    .otherwise(RunningRecordingMethod.UNKNOWN)

data class RunAnalysisPosition(val startedAt: OffsetDateTime, val runId: Long)

data class RunAnalysisRow(
    val runId: Long,
    val startedAt: OffsetDateTime,
    val distanceMeters: Int,
    val durationSec: Long,
    val heartRateBpm: Short,
    val cadenceSpm: Short,
    val source: RunningRecordSource,
    val recordingMethod: RunningRecordingMethod,
    val shoeId: Long?,
)

data class RunAnalysisItem(
    val distanceMeters: Int,
    val durationSec: Long,
    val heartRateBpm: Short,
    val cadenceSpm: Short,
    val orderIndex: Short,
)

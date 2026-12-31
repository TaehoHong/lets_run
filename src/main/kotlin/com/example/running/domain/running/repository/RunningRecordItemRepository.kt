package com.example.running.domain.running.repository

import com.example.running.domain.running.entity.QRunningRecord.Companion.runningRecord
import com.example.running.domain.running.entity.QRunningRecordItem.Companion.runningRecordItem
import com.example.running.domain.running.entity.RunningRecordItem
import com.example.running.domain.running.enums.RunningRecordSource
import com.querydsl.core.types.Projections
import com.querydsl.jpa.impl.JPAQueryFactory
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Modifying
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Repository
import java.time.ZoneOffset

interface RunningRecordItemRepository: JpaRepository<RunningRecordItem, Long>, RunningRecordItemJdbcRepository {
    fun findAllByRunningRecord_IdOrderByOrderIndexAsc(runningRecordId: Long): List<RunningRecordItem>

    fun findAllByRunningRecord_IdAndOrderIndexIn(runningRecordId: Long, orderIndexes: List<Short>): List<RunningRecordItem>

    @Query("select i.gpsPointsJson from RunningRecordItem i where i.runningRecord.id = :id and i.gpsPointsJson is not null order by i.orderIndex")
    fun findRouteSegments(@Param("id") runningRecordId: Long): List<String>

    @Modifying
    @Query("delete from RunningRecordItem i where i.runningRecord.id = :id")
    fun deleteAllByRunningRecord_Id(@Param("id") runningRecordId: Long)
}

@Repository
class RunningRecordItemQueryRepository(
    private val queryFactory: JPAQueryFactory
) {
    fun findAnalysisItems(
        memberId: Long,
        sources: Set<RunningRecordSource>,
        runId: Long,
        limit: Int,
    ): List<RunAnalysisItem> {
        if (sources.none { it in analysisSources }) return emptyList()
        return queryFactory.select(Projections.constructor(
            RunAnalysisItem::class.java, runningRecordItem.distance, runningRecordItem.durationSec,
            runningRecordItem.heartRate, runningRecordItem.cadence, runningRecordItem.orderIndex,
        )).from(runningRecordItem)
            .join(runningRecordItem.runningRecord, runningRecord)
            .where(runningRecord.id.eq(runId), runningRecord.visibleForAnalysis(memberId, sources))
            .orderBy(runningRecordItem.orderIndex.asc(), runningRecordItem.id.asc())
            .limit(limit.toLong())
            .setHint("jakarta.persistence.query.timeout", ANALYSIS_QUERY_TIMEOUT_MS)
            .fetch()
    }
}

interface RunningRecordItemJdbcRepository {
    fun saveInBatch(records: List<RunningRecordItem>)
}

@Repository
class RunningRecordItemJdbcRepositoryImpl(
    private val jdbcTemplate: JdbcTemplate
) :RunningRecordItemJdbcRepository {

    override fun saveInBatch(records: List<RunningRecordItem>) {
        if (records.isEmpty()) return
        
        // 500개씩 분할하여 배치 삽입
        records.chunked(500).forEach { chunk ->
            batchInsert(chunk)
        }
    }

    private fun batchInsert(records: List<RunningRecordItem>) {
        val sql = """
            INSERT INTO running_record_item(
                running_record_id, distance, duration_sec, cadence, heart_rate, 
                min_heart_rate, max_heart_rate, order_index, start_datetime,
                end_datetime, gps_points_json
            ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
        """.trimIndent()

        val batchArgs = records.map { record ->
            arrayOf<Any?>(
                record.runningRecord.id,
                record.distance,
                record.durationSec,
                record.cadence,
                record.heartRate,
                record.minHeartRate,
                record.maxHeartRate,
                record.orderIndex,
                // DATETIME stores UTC wall time. Passing an offset value lets the driver shift it.
                record.startDatetime.withOffsetSameInstant(ZoneOffset.UTC).toLocalDateTime(),
                record.endDatetime.withOffsetSameInstant(ZoneOffset.UTC).toLocalDateTime(),
                record.gpsPointsJson
            )
        }

        jdbcTemplate.batchUpdate(sql, batchArgs)
    }
}

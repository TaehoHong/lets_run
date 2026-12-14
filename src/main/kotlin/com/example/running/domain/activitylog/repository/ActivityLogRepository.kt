package com.example.running.domain.activitylog.repository

import com.example.running.domain.activitylog.entity.ActivityLog
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate
import org.springframework.stereotype.Repository
import java.nio.ByteBuffer
import java.time.LocalDateTime

@Repository
class ActivityLogRepository(private val jdbc: NamedParameterJdbcTemplate) {
    fun append(logs: List<ActivityLog>) {
        jdbc.batchUpdate(
            """
            INSERT INTO activity_log (user_id, event_type, event_key, recorded_datetime)
            VALUES (:userId, :kind, :key, :recordedAt)
            ON DUPLICATE KEY UPDATE id = id
            """.trimIndent(),
            logs.map { log ->
                val key = ByteBuffer.allocate(16).putLong(log.eventId.mostSignificantBits).putLong(log.eventId.leastSignificantBits).array()
                MapSqlParameterSource("userId", log.userId).addValue("kind", log.type.name)
                    .addValue("key", key).addValue("recordedAt", log.recordedAt)
            }.toTypedArray(),
        )
    }

    fun setPurgeAfter(userId: Long, expiry: LocalDateTime) {
        jdbc.update(
            "UPDATE activity_log SET purge_after_datetime = :expiry WHERE user_id = :userId AND purge_after_datetime IS NULL",
            mapOf("userId" to userId, "expiry" to expiry),
        )
    }

    fun deleteExpired(now: LocalDateTime, limit: Int): Int = jdbc.update(
        """
        DELETE FROM activity_log WHERE purge_after_datetime IS NOT NULL AND purge_after_datetime <= :now
        ORDER BY purge_after_datetime LIMIT :limit
        """.trimIndent(), mapOf("now" to now, "limit" to limit),
    )
}

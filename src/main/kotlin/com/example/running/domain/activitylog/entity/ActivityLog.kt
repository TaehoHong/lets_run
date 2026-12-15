package com.example.running.domain.activitylog.entity

import com.example.running.domain.activitylog.model.ActivityLogType
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.GeneratedValue
import jakarta.persistence.GenerationType
import jakarta.persistence.Id
import jakarta.persistence.Table
import org.hibernate.annotations.JdbcTypeCode
import org.hibernate.type.SqlTypes
import java.time.LocalDateTime
import java.util.UUID

@Entity
@Table(name = "activity_log")
class ActivityLog(
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(columnDefinition = "BIGINT UNSIGNED")
    val id: Long = 0,

    @Column(name = "user_id", nullable = false, columnDefinition = "BIGINT UNSIGNED")
    val userId: Long,

    @Enumerated(EnumType.STRING)
    @Column(name = "event_type", nullable = false, length = 24)
    val type: ActivityLogType,

    @JdbcTypeCode(SqlTypes.BINARY)
    @Column(name = "event_key", nullable = false, columnDefinition = "BINARY(16)")
    val eventId: UUID,

    @Column(name = "recorded_datetime", nullable = false, columnDefinition = "DATETIME(6)")
    val recordedAt: LocalDateTime,

    @Column(name = "purge_after_datetime", columnDefinition = "DATETIME(6)")
    val purgeAfter: LocalDateTime? = null,
)

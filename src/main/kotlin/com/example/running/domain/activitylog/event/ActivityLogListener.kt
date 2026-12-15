package com.example.running.domain.activitylog.event

import com.example.running.domain.activitylog.model.ActivityLogEvent
import com.example.running.domain.activitylog.service.ActivityLogService
import io.github.oshai.kotlinlogging.KotlinLogging
import org.springframework.stereotype.Component
import org.springframework.transaction.event.TransactionPhase
import org.springframework.transaction.event.TransactionalEventListener
import java.time.LocalDateTime

data class ServerActivityLogRecorded(val userId: Long, val entry: ActivityLogEvent, val recordedAt: LocalDateTime)

@Component
class ActivityLogListener(private val activityLogService: ActivityLogService) {
    private val log = KotlinLogging.logger {}

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    fun onRecorded(event: ServerActivityLogRecorded) {
        try {
            activityLogService.saveAll(event.userId, listOf(event.entry), event.recordedAt)
        } catch (_: RuntimeException) {
            log.warn { "Server activity log write failed, event=${event.entry.kind.name}" }
        }
    }
}

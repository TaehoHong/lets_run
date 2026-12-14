package com.example.running.domain.activitylog.service

import com.example.running.domain.activitylog.entity.ActivityLog
import com.example.running.domain.activitylog.model.ActivityLogEvent
import com.example.running.domain.activitylog.repository.ActivityLogRepository
import com.example.running.domain.user.repository.UserRepository
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.time.LocalDateTime

@Service
class ActivityLogService(
    private val userRepository: UserRepository,
    private val activityLogRepository: ActivityLogRepository,
) {
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    fun saveAll(userId: Long, entries: List<ActivityLogEvent>, recordedAt: LocalDateTime) {
        // The withdrawal workflow locks the same member row before setting the expiry.
        val owner = userRepository.findByIdForUpdate(userId) ?: return
        if (!owner.isEnabled || owner.isDeleted) return

        activityLogRepository.append(entries.map { entry ->
            ActivityLog(userId = owner.id, type = entry.kind, eventId = entry.key, recordedAt = recordedAt)
        })
    }
}

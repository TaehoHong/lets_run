package com.example.running.domain.activitylog.service

import com.example.running.domain.activitylog.repository.ActivityLogRepository
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.time.LocalDateTime

@Service
class ActivityLogRetentionService(private val activityLogRepository: ActivityLogRepository) {
    @Transactional(propagation = Propagation.MANDATORY)
    fun schedulePurgeOnWithdrawal(userId: Long, withdrawnAt: LocalDateTime) {
        activityLogRepository.setPurgeAfter(userId, withdrawnAt.plusYears(1))
    }

    fun purgeExpired(now: LocalDateTime) {
        repeat(MAX_BATCHES) {
            if (activityLogRepository.deleteExpired(now, BATCH_SIZE) < BATCH_SIZE) return
        }
    }

    private companion object {
        const val BATCH_SIZE = 1000
        const val MAX_BATCHES = 20
    }
}

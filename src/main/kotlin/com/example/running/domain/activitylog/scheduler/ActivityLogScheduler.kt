package com.example.running.domain.activitylog.scheduler

import com.example.running.domain.activitylog.service.ActivityLogRetentionService
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component
import java.time.LocalDateTime
import java.time.ZoneOffset

@Component
class ActivityLogScheduler(private val retention: ActivityLogRetentionService) {
    @Scheduled(fixedDelayString = "PT1H")
    fun purgeExpired() = retention.purgeExpired(LocalDateTime.now(ZoneOffset.UTC))
}

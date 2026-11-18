package com.example.running.domain.notification.service

import com.example.running.domain.league.service.LeagueRankDropKind
import com.example.running.domain.league.service.LeagueRankDropped
import com.example.running.domain.notification.repository.NotificationPushRepository
import com.example.running.domain.notification.repository.NotificationRepository
import com.example.running.domain.notification.repository.NotificationType
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.time.Instant

data class NotificationsReadyForPush(val notificationIds: List<Long>)

@Service
@Transactional(propagation = Propagation.REQUIRES_NEW, isolation = Isolation.READ_COMMITTED)
class NotificationPushRegistrationService(
    private val queue: NotificationPushRepository,
    private val repository: NotificationRepository,
    private val notifications: NotificationService,
) {
    fun register(event: NotificationsReadyForPush) {
        queue.enqueueNotifications(event.notificationIds, Instant.now())
    }

    fun registerRankDrop(event: LeagueRankDropped) {
        val type = when (event.kind) {
            LeagueRankDropKind.PROMOTION_LOST -> NotificationType.LEAGUE_PROMOTION_LOST
            LeagueRankDropKind.RELEGATION_RISK -> NotificationType.LEAGUE_RELEGATION_RISK
        }
        val key = "${type.name}:${event.eventId}"
        // Keep the user lock and duplicate check through the queue insert.
        if (!repository.isActive(event.userId, forUpdate = true) || queue.rankDropAlreadyQueued(event.userId, type, key)) return
        val id = notifications.createRankDrop(event, type, key)
        queue.enqueueNotifications(listOf(id), Instant.now())
    }
}

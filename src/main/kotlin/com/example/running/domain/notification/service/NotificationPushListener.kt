package com.example.running.domain.notification.service

import com.example.running.domain.league.service.LeagueRankDropped
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.core.task.TaskExecutor
import org.springframework.stereotype.Component
import org.springframework.transaction.event.TransactionPhase
import org.springframework.transaction.event.TransactionalEventListener

@Component
class NotificationPushListener(
    @Qualifier("taskScheduler") private val executor: TaskExecutor,
    private val registration: NotificationPushRegistrationService,
) {
    private val logger = LoggerFactory.getLogger(javaClass)

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    fun onNotificationsCreated(event: NotificationsReadyForPush) {
        dispatch(event.notificationIds.firstOrNull() ?: return) { registration.register(event) }
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    fun onRankDrop(event: LeagueRankDropped) {
        dispatch(event.eventId) { registration.registerRankDrop(event) }
    }

    private fun dispatch(reference: Any, register: () -> Unit) {
        try {
            executor.execute {
                try {
                    register()
                } catch (error: Exception) {
                    logger.error("Could not register notification push for {}", reference, error)
                }
            }
        } catch (error: Exception) {
            logger.error("Could not dispatch notification push registration for {}", reference, error)
        }
    }
}

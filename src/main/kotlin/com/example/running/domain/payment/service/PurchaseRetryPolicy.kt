package com.example.running.domain.payment.service

import com.example.running.domain.payment.enums.PurchaseStatus
import java.time.Duration
import java.time.Instant

internal object PurchaseRetryPolicy {
    val lease = Duration.ofMinutes(2)
    val grantedInterval = Duration.ofDays(1)
    private val acknowledgementInterval = Duration.ofMinutes(1)
    private val pendingInterval = Duration.ofMinutes(10)
    private val maxPurchaseDelay = Duration.ofHours(1)
    private val maxWebhookDelay = Duration.ofDays(1)

    fun nextCheck(now: Instant, status: PurchaseStatus, needsAcknowledgement: Boolean): Instant? = when {
        needsAcknowledgement -> now.plus(acknowledgementInterval)
        status == PurchaseStatus.PENDING -> now.plus(pendingInterval)
        status == PurchaseStatus.GRANTED -> now.plus(grantedInterval)
        else -> null
    }

    fun purchaseRetryDelay(retryCount: Int) = backoff(retryCount, maxPurchaseDelay)

    fun webhookRetryDelay(attempt: Int) = backoff(attempt, maxWebhookDelay)

    private fun backoff(attempt: Int, limit: Duration): Duration {
        var minutes = 1L
        val maxMinutes = limit.toMinutes()
        repeat(attempt) {
            minutes *= 2
            if (minutes >= maxMinutes) return limit
        }
        return Duration.ofMinutes(minutes)
    }
}

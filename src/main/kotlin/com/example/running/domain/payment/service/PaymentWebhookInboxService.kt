package com.example.running.domain.payment.service

import com.example.running.domain.payment.enums.StorePlatformCode
import com.example.running.domain.payment.model.StoreEvent
import com.example.running.domain.payment.repository.BillingWebhookInboxRepository
import com.example.running.domain.payment.repository.ClaimedWebhook
import java.time.Instant
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional

@Service
class PaymentWebhookInboxService(
    private val events: BillingWebhookInboxRepository,
    private val cipher: PaymentTokenCipher,
) {
    fun receive(event: StoreEvent) {
        val payload = event.proof?.let { cipher.encrypt(it, webhookContext(event.platform, event.scope, event.id)) }
        events.insertIfAbsent(event, payload)
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    fun claimNextEvent(platform: StorePlatformCode) =
        events.claimNextPendingEvent(platform, PurchaseRetryPolicy.lease)

    fun decryptProof(platform: StorePlatformCode, event: ClaimedWebhook) =
        cipher.decrypt(event.payloadEncrypted, webhookContext(platform, event.eventScope, event.externalEventId))

    fun complete(event: ClaimedWebhook, purchaseId: Long) =
        events.markCompleted(event.id, event.retryCount, purchaseId, Instant.now())

    fun reschedule(event: ClaimedWebhook) {
        val nextRetry = Instant.now().plus(PurchaseRetryPolicy.webhookRetryDelay(event.retryCount))
        events.rescheduleAfterFailure(event.id, event.retryCount, nextRetry)
    }
}

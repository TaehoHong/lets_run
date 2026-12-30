package com.example.running.domain.payment.service

import com.example.running.domain.payment.enums.ChangeSource
import com.example.running.domain.payment.enums.StorePlatformCode
import com.example.running.domain.payment.store.StoreVerifierRegistry
import com.fasterxml.jackson.databind.JsonNode
import io.github.oshai.kotlinlogging.KotlinLogging
import org.springframework.stereotype.Service

@Service
class PaymentNotificationService(
    private val stores: StoreVerifierRegistry,
    private val inbox: PaymentWebhookInboxService,
    private val purchases: PurchaseService,
) {
    private val log = KotlinLogging.logger {}

    fun receive(platform: StorePlatformCode, authorization: String?, body: JsonNode) {
        val event = stores.get(platform).verifyNotification(authorization, body)
        inbox.receive(event)
    }

    fun processNextNotification(platform: StorePlatformCode): Boolean {
        val event = inbox.claimNextEvent(platform) ?: return false
        try {
            val proof = inbox.decryptProof(platform, event)
            val receipt = purchases.verifyAndRecord(null, platform, proof, null, ChangeSource.NOTIFICATION)
            inbox.complete(event, receipt.id)
        } catch (_: Exception) {
            inbox.reschedule(event)
            log.warn { "Payment notification failed, eventId=${event.id}, attempt=${event.retryCount}" }
        }
        return true
    }
}

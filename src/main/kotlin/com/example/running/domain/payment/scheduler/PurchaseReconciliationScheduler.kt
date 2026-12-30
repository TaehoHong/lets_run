package com.example.running.domain.payment.scheduler

import com.example.running.domain.payment.enums.StorePlatformCode
import com.example.running.domain.payment.repository.BillingPurchaseRepository
import com.example.running.domain.payment.repository.BillingWebhookInboxRepository
import com.example.running.domain.payment.service.PaymentNotificationService
import com.example.running.domain.payment.service.PurchaseService
import com.example.running.domain.payment.store.StoreVerifierRegistry
import io.github.oshai.kotlinlogging.KotlinLogging
import java.util.concurrent.TimeUnit
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component

private const val NOTIFICATIONS_PER_PLATFORM = 20
private const val PURCHASES_PER_PLATFORM = 50

@Component
class PurchaseReconciliationScheduler(
    private val notifications: PaymentNotificationService,
    private val purchases: BillingPurchaseRepository,
    private val inbox: BillingWebhookInboxRepository,
    private val purchaseService: PurchaseService,
    private val stores: StoreVerifierRegistry,
) {
    private val log = KotlinLogging.logger {}

    @Scheduled(fixedDelay = 5, timeUnit = TimeUnit.SECONDS)
    fun processNotifications() =
        processBatch(NOTIFICATIONS_PER_PLATFORM, notifications::processNextNotification)

    @Scheduled(fixedDelay = 1, timeUnit = TimeUnit.HOURS)
    fun reportProcessingDelays() {
        for (platform in stores.acknowledgementPlatforms) {
            val pending = purchases.findPendingAcknowledgements(platform)
            if (pending.count > 0) {
                log.warn { "$platform pendingAcknowledgements=${pending.count}, oldestPurchase=${pending.oldestPurchase}" }
            }
        }
        for (platform in stores.platforms) {
            val failed = inbox.countFailedByPlatform(platform)
            if (failed > 0) log.warn { "$platform failedWebhooks=$failed" }
        }
    }

    @Scheduled(fixedDelay = 1, timeUnit = TimeUnit.MINUTES)
    fun reconcilePurchases() =
        processBatch(PURCHASES_PER_PLATFORM, purchaseService::reconcileNextPurchase)

    private inline fun processBatch(limit: Int, processNext: (StorePlatformCode) -> Boolean) {
        for (platform in stores.platforms) {
            for (i in 1..limit) {
                if (!processNext(platform)) break
            }
        }
    }
}

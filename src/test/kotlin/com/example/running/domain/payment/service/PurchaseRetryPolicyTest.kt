package com.example.running.domain.payment.service

import com.example.running.domain.payment.enums.PurchaseStatus
import java.time.Duration
import java.time.Instant
import kotlin.test.assertEquals
import kotlin.test.assertNull
import org.junit.jupiter.api.Test

class PurchaseRetryPolicyTest {
    @Test
    fun `purchase and webhook retries retain their own first delay and cap`() {
        assertEquals(Duration.ofMinutes(1), PurchaseRetryPolicy.purchaseRetryDelay(0))
        assertEquals(Duration.ofMinutes(32), PurchaseRetryPolicy.purchaseRetryDelay(5))
        assertEquals(Duration.ofHours(1), PurchaseRetryPolicy.purchaseRetryDelay(6))
        assertEquals(Duration.ofMinutes(2), PurchaseRetryPolicy.webhookRetryDelay(1))
        assertEquals(Duration.ofMinutes(1024), PurchaseRetryPolicy.webhookRetryDelay(10))
        assertEquals(Duration.ofDays(1), PurchaseRetryPolicy.webhookRetryDelay(Int.MAX_VALUE))
    }

    @Test
    fun `unacknowledged grants are checked before the daily reconciliation`() {
        val now = Instant.EPOCH
        assertEquals(now.plusSeconds(60), PurchaseRetryPolicy.nextCheck(now, PurchaseStatus.GRANTED, true))
        assertEquals(now.plusSeconds(600), PurchaseRetryPolicy.nextCheck(now, PurchaseStatus.PENDING, false))
        assertEquals(now.plus(Duration.ofDays(1)), PurchaseRetryPolicy.nextCheck(now, PurchaseStatus.GRANTED, false))
        assertNull(PurchaseRetryPolicy.nextCheck(now, PurchaseStatus.REVOKED, false))
        assertNull(PurchaseRetryPolicy.nextCheck(now, PurchaseStatus.CANCELED, false))
    }
}

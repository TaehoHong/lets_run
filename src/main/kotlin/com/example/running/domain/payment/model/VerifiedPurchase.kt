package com.example.running.domain.payment.model

import com.example.running.domain.payment.enums.PurchaseStatus
import java.math.BigDecimal
import java.time.Instant

data class VerifiedPurchase(
    val accountUuid: String,
    val sku: String,
    val key: String,
    val status: PurchaseStatus,
    val purchasedAt: Instant?,
    val transactionId: String? = null,
    val orderId: String? = null,
    val amount: BigDecimal? = null,
    val currency: String? = null,
    val acknowledged: Boolean = false,
    val isConsumable: Boolean = false,
    val consumed: Boolean = false,
) {
    override fun toString() = "VerifiedPurchase(status=$status)"
}

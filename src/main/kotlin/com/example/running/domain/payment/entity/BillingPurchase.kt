package com.example.running.domain.payment.entity

import com.example.running.domain.common.entity.BaseDatetime
import com.example.running.domain.payment.enums.ChangeSource
import com.example.running.domain.payment.enums.PurchaseStatus
import com.example.running.domain.payment.model.VerifiedPurchase
import jakarta.persistence.*
import java.math.BigDecimal
import java.time.Instant
import org.hibernate.annotations.DynamicUpdate

@Entity
@Table(name = "billing_purchase")
@DynamicUpdate
class BillingPurchase(
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "id", nullable = false, columnDefinition = "BIGINT UNSIGNED")
    val id: Long = 0,

    @Column(name = "user_id", nullable = false, columnDefinition = "BIGINT UNSIGNED")
    val userId: Long,

    @Column(name = "platform_id", nullable = false, columnDefinition = "TINYINT UNSIGNED")
    val platformId: Int,

    @Column(name = "environment", nullable = false, columnDefinition = "VARCHAR(16)")
    val environment: String,

    @Column(name = "app_id", nullable = false, columnDefinition = "VARCHAR(255)")
    val appId: String,

    @Column(name = "store_sku", nullable = false, columnDefinition = "VARCHAR(255)")
    val storeSku: String,

    @Column(name = "paid_currency_amount", columnDefinition = "INT UNSIGNED")
    val paidCurrencyAmount: Int? = null,

    @Column(name = "purchase_key_hash", nullable = false, columnDefinition = "CHAR(43)")
    val purchaseKeyHash: String,

    @Column(name = "purchase_key_encrypted", nullable = false, columnDefinition = "TEXT")
    val purchaseKeyEncrypted: String,

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, columnDefinition = "VARCHAR(16)")
    var status: PurchaseStatus,

    @Column(name = "last_verified_datetime", nullable = false, columnDefinition = "DATETIME(3)")
    var lastVerifiedDatetime: Instant,

    @Column(name = "store_transaction_id", columnDefinition = "VARCHAR(255)")
    var storeTransactionId: String? = null,

    @Column(name = "store_order_id", columnDefinition = "VARCHAR(255)")
    var storeOrderId: String? = null,

    @Column(name = "purchase_amount", columnDefinition = "DECIMAL(20,6)")
    var purchaseAmount: BigDecimal? = null,

    @Column(name = "currency_code", columnDefinition = "VARCHAR(3)")
    var currencyCode: String? = null,

    @Column(name = "purchased_datetime", columnDefinition = "DATETIME(3)")
    var purchasedDatetime: Instant? = null,

    @Column(name = "granted_datetime", columnDefinition = "DATETIME(3)")
    var grantedDatetime: Instant? = null,

    @Column(name = "revoked_datetime", columnDefinition = "DATETIME(3)")
    var revokedDatetime: Instant? = null,

    @Column(name = "acknowledged_datetime", columnDefinition = "DATETIME(3)")
    var acknowledgedDatetime: Instant? = null,

    @Column(name = "next_retry_datetime", columnDefinition = "DATETIME(3)")
    var nextRetryDatetime: Instant? = null,

    @Column(name = "retry_count", nullable = false, columnDefinition = "INT UNSIGNED")
    var retryCount: Int = 0,

    @Version
    @Column(name = "version", nullable = false, columnDefinition = "BIGINT UNSIGNED")
    var version: Long = 0
) : BaseDatetime() {

    fun applyVerification(purchase: VerifiedPurchase, newStatus: PurchaseStatus, source: ChangeSource, now: Instant) {
        if (source != ChangeSource.RECONCILIATION || storeTransactionId == null) {
            storeTransactionId = purchase.transactionId ?: storeTransactionId
        }
        storeOrderId = purchase.orderId ?: storeOrderId
        purchasedDatetime = purchase.purchasedAt ?: purchasedDatetime
        purchaseAmount = purchase.amount ?: purchaseAmount
        currencyCode = purchase.currency ?: currencyCode
        lastVerifiedDatetime = now
        status = newStatus
        if (status == PurchaseStatus.GRANTED && grantedDatetime == null) grantedDatetime = now
        revokedDatetime = if (status == PurchaseStatus.REVOKED) revokedDatetime ?: now else null
        if (isAcknowledgedByStore(purchase) && acknowledgedDatetime == null) acknowledgedDatetime = now
    }

    fun isAcknowledgedByStore(purchase: VerifiedPurchase): Boolean =
        if (paidCurrencyAmount != null) purchase.consumed else purchase.acknowledged
}

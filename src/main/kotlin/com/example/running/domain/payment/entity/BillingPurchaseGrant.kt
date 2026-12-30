package com.example.running.domain.payment.entity

import jakarta.persistence.*
import java.time.Instant

@Entity
@Table(name = "billing_purchase_grant")
class BillingPurchaseGrant(
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "id", nullable = false, columnDefinition = "BIGINT UNSIGNED")
    val id: Long = 0,

    @Column(name = "purchase_id", nullable = false, columnDefinition = "BIGINT UNSIGNED")
    val purchaseId: Long,

    @Column(name = "item_id", nullable = false, columnDefinition = "BIGINT UNSIGNED")
    val itemId: Long,

    @Column(name = "user_item_id", columnDefinition = "BIGINT UNSIGNED")
    val userItemId: Long?,

    @Column(name = "granted_datetime", nullable = false, columnDefinition = "DATETIME(3)")
    val grantedDatetime: Instant
)

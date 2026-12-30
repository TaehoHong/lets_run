package com.example.running.domain.payment.entity

import com.example.running.domain.common.entity.CreatedDatetime
import com.example.running.domain.payment.enums.ChangeSource
import com.example.running.domain.payment.enums.PurchaseStatus
import jakarta.persistence.*
import java.time.Instant

@Entity
@Table(name = "billing_purchase_status_history")
class BillingPurchaseStatusHistory(
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "id", nullable = false, columnDefinition = "BIGINT UNSIGNED")
    val id: Long = 0,

    @Column(name = "purchase_id", nullable = false, columnDefinition = "BIGINT UNSIGNED")
    val purchaseId: Long,

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, columnDefinition = "VARCHAR(16)")
    val status: PurchaseStatus,

    @Enumerated(EnumType.STRING)
    @Column(name = "change_source", nullable = false, columnDefinition = "VARCHAR(24)")
    val changeSource: ChangeSource,

    @Column(name = "reason_code", columnDefinition = "VARCHAR(64)")
    val reasonCode: String? = null,

    @Column(name = "event_datetime", nullable = false, columnDefinition = "DATETIME(3)")
    val eventDatetime: Instant
) : CreatedDatetime()

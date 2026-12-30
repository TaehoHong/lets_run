package com.example.running.domain.payment.entity

import com.example.running.domain.common.entity.BaseDatetime
import com.example.running.domain.payment.enums.WebhookStatus
import jakarta.persistence.*
import java.time.Instant
import org.hibernate.annotations.DynamicUpdate

@Entity
@Table(name = "billing_webhook_inbox")
@DynamicUpdate
class BillingWebhookInbox(
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "id", nullable = false, columnDefinition = "BIGINT UNSIGNED")
    val id: Long = 0,

    @Column(name = "purchase_id", columnDefinition = "BIGINT UNSIGNED")
    var purchaseId: Long? = null,

    @Column(name = "platform_id", nullable = false, columnDefinition = "TINYINT UNSIGNED")
    val platformId: Int,

    @Column(name = "event_scope", nullable = false, columnDefinition = "VARCHAR(512)")
    val eventScope: String,

    @Column(name = "external_event_id", nullable = false, columnDefinition = "VARCHAR(255)")
    val externalEventId: String,

    @Column(name = "event_type", nullable = false, columnDefinition = "VARCHAR(64)")
    val eventType: String,

    @Column(name = "payload_encrypted", columnDefinition = "LONGTEXT")
    var payloadEncrypted: String?,

    @Enumerated(EnumType.STRING)
    @Column(name = "processing_status", nullable = false, columnDefinition = "VARCHAR(16)")
    var processingStatus: WebhookStatus,

    @Column(name = "retry_count", nullable = false, columnDefinition = "INT UNSIGNED")
    var retryCount: Int = 0,

    @Column(name = "next_retry_datetime", columnDefinition = "DATETIME(3)")
    var nextRetryDatetime: Instant? = null,

    @Column(name = "lock_expire_datetime", columnDefinition = "DATETIME(3)")
    var lockExpireDatetime: Instant? = null,

    @Column(name = "last_error_code", columnDefinition = "VARCHAR(64)")
    var lastErrorCode: String? = null,

    @Column(name = "event_datetime", nullable = false, columnDefinition = "DATETIME(3)")
    val eventDatetime: Instant,

    @Column(name = "processed_datetime", columnDefinition = "DATETIME(3)")
    var processedDatetime: Instant? = null
) : BaseDatetime()

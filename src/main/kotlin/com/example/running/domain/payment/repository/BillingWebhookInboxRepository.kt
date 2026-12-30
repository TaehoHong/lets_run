package com.example.running.domain.payment.repository

import com.example.running.domain.payment.entity.BillingWebhookInbox
import com.example.running.domain.payment.enums.StorePlatformCode
import com.example.running.domain.payment.enums.WebhookStatus
import com.example.running.domain.payment.model.StoreEvent
import java.time.Duration
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneOffset
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Modifying
import org.springframework.data.jpa.repository.Query
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Repository
import org.springframework.transaction.annotation.Transactional

interface BillingWebhookInboxRepository: JpaRepository<BillingWebhookInbox, Long>, BillingWebhookInboxJdbcRepository {

    @Query("""
        select count(w) from BillingWebhookInbox w
        join StorePlatform p on p.id = w.platformId
        where p.code = :platform and w.processingStatus = FAILED
    """)
    fun countFailedByPlatform(platform: StorePlatformCode): Long

    @Transactional
    @Modifying
    @Query("""
        update BillingWebhookInbox w set w.processingStatus = COMPLETED, w.purchaseId = :purchaseId,
            w.processedDatetime = :now, w.payloadEncrypted = null, w.lockExpireDatetime = null,
            w.nextRetryDatetime = null, w.lastErrorCode = null
        where w.id = :id and w.processingStatus = PROCESSING and w.retryCount = :attempt
    """)
    fun markCompleted(id: Long, attempt: Int, purchaseId: Long, now: Instant)

    @Transactional
    @Modifying
    @Query("""
        update BillingWebhookInbox w set w.processingStatus = FAILED, w.lockExpireDatetime = null,
            w.lastErrorCode = 'VERIFICATION_FAILED', w.nextRetryDatetime = :nextRetry
        where w.id = :id and w.processingStatus = PROCESSING and w.retryCount = :attempt
    """)
    fun rescheduleAfterFailure(id: Long, attempt: Int, nextRetry: Instant)
}

class ClaimedWebhook(
    val id: Long,
    val eventScope: String,
    val externalEventId: String,
    val payloadEncrypted: String,
    val retryCount: Int,
)

interface BillingWebhookInboxJdbcRepository {
    fun insertIfAbsent(event: StoreEvent, encryptedProof: String?)
    fun claimNextPendingEvent(platform: StorePlatformCode, lease: Duration): ClaimedWebhook?
}

@Repository
class BillingWebhookInboxJdbcRepositoryImpl(private val jdbc: JdbcClient) : BillingWebhookInboxJdbcRepository {

    override fun insertIfAbsent(event: StoreEvent, encryptedProof: String?) {
        val status = if (encryptedProof == null) WebhookStatus.IGNORED else WebhookStatus.READY
        jdbc.sql("""
            INSERT INTO billing_webhook_inbox (platform_id, event_scope, external_event_id, event_type,
                payload_encrypted, event_datetime, processing_status, next_retry_datetime, processed_datetime)
            SELECT id, :scope, :eventId, :type, :payload, :eventTime, :status,
                IF(:ready, UTC_TIMESTAMP(3), NULL), IF(:ready, NULL, UTC_TIMESTAMP(3))
            FROM store_platform WHERE code = :platform
            ON DUPLICATE KEY UPDATE id = billing_webhook_inbox.id
        """).param("platform", event.platform.name)
            .param("scope", event.scope)
            .param("eventId", event.id)
            .param("type", event.type)
            .param("payload", encryptedProof)
            .param("eventTime", LocalDateTime.ofInstant(event.time, ZoneOffset.UTC))
            .param("status", status.name)
            .param("ready", status == WebhookStatus.READY)
            .update()
    }

    override fun claimNextPendingEvent(platform: StorePlatformCode, lease: Duration): ClaimedWebhook? {
        val claim = jdbc.sql("""
            SELECT w.id, w.event_scope, w.external_event_id, w.payload_encrypted, w.retry_count + 1 AS retry_count
            FROM billing_webhook_inbox w
            WHERE w.platform_id = (SELECT id FROM store_platform WHERE code = :platform) AND (
                (w.processing_status IN (:pending) AND w.next_retry_datetime <= UTC_TIMESTAMP(3))
                OR (w.processing_status = :processing AND w.lock_expire_datetime <= UTC_TIMESTAMP(3))
            )
            ORDER BY w.id LIMIT 1 FOR UPDATE SKIP LOCKED
        """).param("platform", platform.name)
            .param("pending", listOf(WebhookStatus.READY.name, WebhookStatus.FAILED.name))
            .param("processing", WebhookStatus.PROCESSING.name)
            .query(ClaimedWebhook::class.java).optional().orElse(null) ?: return null

        jdbc.sql("""
            UPDATE billing_webhook_inbox SET processing_status = :processing, retry_count = :attempt,
                lock_expire_datetime = TIMESTAMPADD(SECOND, :leaseSeconds, UTC_TIMESTAMP(3))
            WHERE id = :id
        """).param("id", claim.id)
            .param("processing", WebhookStatus.PROCESSING.name)
            .param("attempt", claim.retryCount)
            .param("leaseSeconds", lease.seconds)
            .update()
        return claim
    }
}

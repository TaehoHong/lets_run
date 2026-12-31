package com.example.running.domain.payment.repository

import com.example.running.domain.payment.config.StoreContext
import com.example.running.domain.payment.entity.BillingPurchase
import com.example.running.domain.payment.entity.QBillingPurchase.Companion.billingPurchase
import com.example.running.domain.payment.entity.QStorePlatform.Companion.storePlatform
import com.example.running.domain.payment.enums.PurchaseStatus
import com.example.running.domain.payment.enums.StorePlatformCode
import com.querydsl.jpa.impl.JPAQueryFactory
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

interface BillingPurchaseRepository: JpaRepository<BillingPurchase, Long>, QBillingPurchaseRepository,
    BillingPurchaseJdbcRepository {

    @Transactional
    @Modifying
    @Query("""
        update BillingPurchase p set p.acknowledgedDatetime = :now, p.retryCount = 0,
            p.nextRetryDatetime = :nextCheck, p.version = p.version + 1
        where p.id = :id and p.version = :version and p.status = GRANTED and p.acknowledgedDatetime is null
    """)
    fun markAcknowledged(id: Long, version: Long, now: Instant, nextCheck: Instant)

    @Transactional
    @Modifying
    @Query(value = """
        UPDATE billing_purchase SET next_retry_datetime = TIMESTAMPADD(SECOND, :delaySeconds, UTC_TIMESTAMP(3)),
            retry_count = retry_count + 1, version = version + 1 WHERE id = :id AND version = :version
    """, nativeQuery = true)
    fun rescheduleAfterFailure(id: Long, version: Long, delaySeconds: Long)
}

interface QBillingPurchaseRepository {
    fun findVersionByKeyHash(platform: StorePlatformCode, hash: String): Long?
    fun findByKeyHash(platform: StorePlatformCode, hash: String): BillingPurchase?
    fun findPendingAcknowledgements(platform: StorePlatformCode): PendingAcknowledgements
}

data class PendingAcknowledgements(val count: Long, val oldestPurchase: Instant?)

@Repository
class QBillingPurchaseRepositoryImpl(
    private val queryFactory: JPAQueryFactory,
    private val store: StoreContext,
) : QBillingPurchaseRepository {

    private fun storePurchases(platform: StorePlatformCode) = queryFactory.from(billingPurchase)
        .join(storePlatform).on(storePlatform.id.eq(billingPurchase.platformId))
        .where(storePlatform.code.eq(platform), billingPurchase.appId.eq(store.appId),
            billingPurchase.environment.eq(store.environment(platform)))

    override fun findVersionByKeyHash(platform: StorePlatformCode, hash: String): Long? =
        storePurchases(platform).select(billingPurchase.version)
            .where(billingPurchase.purchaseKeyHash.eq(hash))
            .fetchOne()

    override fun findByKeyHash(platform: StorePlatformCode, hash: String): BillingPurchase? =
        storePurchases(platform).select(billingPurchase)
            .where(billingPurchase.purchaseKeyHash.eq(hash))
            .fetchOne()

    override fun findPendingAcknowledgements(platform: StorePlatformCode): PendingAcknowledgements {
        val count = billingPurchase.id.count()
        val oldest = billingPurchase.purchasedDatetime.coalesce(billingPurchase.grantedDatetime).min()
        val result = storePurchases(platform).select(count, oldest)
            .where(billingPurchase.status.eq(PurchaseStatus.GRANTED), billingPurchase.acknowledgedDatetime.isNull)
            .fetchOne()!!
        return PendingAcknowledgements(result[count]!!, result[oldest])
    }
}

class ClaimedPurchase(
    val id: Long,
    val storeSku: String,
    val purchaseKeyHash: String,
    val purchaseKeyEncrypted: String,
    val version: Long,
    val retryCount: Int,
)

interface BillingPurchaseJdbcRepository {
    fun databaseTime(): Instant
    fun claimNextDuePurchase(platform: StorePlatformCode, lease: Duration): ClaimedPurchase?
}

@Repository
class BillingPurchaseJdbcRepositoryImpl(
    private val jdbc: JdbcClient,
    private val store: StoreContext,
) : BillingPurchaseJdbcRepository {
    override fun databaseTime(): Instant = jdbc.sql("SELECT UTC_TIMESTAMP(3)")
        .query(LocalDateTime::class.java).single().toInstant(ZoneOffset.UTC)

    override fun claimNextDuePurchase(platform: StorePlatformCode, lease: Duration): ClaimedPurchase? {
        val claim = jdbc.sql("""
            SELECT b.id, b.store_sku, b.purchase_key_hash, b.purchase_key_encrypted, b.version + 1 AS version, b.retry_count
            FROM billing_purchase b
            WHERE b.platform_id = (SELECT id FROM store_platform WHERE code = :platform)
              AND b.app_id = :appId AND b.environment = :environment AND b.next_retry_datetime <= UTC_TIMESTAMP(3)
            ORDER BY b.next_retry_datetime, b.id LIMIT 1 FOR UPDATE SKIP LOCKED
        """).param("platform", platform.name)
            .param("appId", store.appId)
            .param("environment", store.environment(platform))
            .query(ClaimedPurchase::class.java).optional().orElse(null) ?: return null

        // 잠근 행의 새 버전을 저장해 만료된 작업자의 응답을 거른다.
        jdbc.sql("""
            UPDATE billing_purchase SET version = :version,
                next_retry_datetime = TIMESTAMPADD(SECOND, :leaseSeconds, UTC_TIMESTAMP(3))
            WHERE id = :id
        """).param("id", claim.id)
            .param("version", claim.version)
            .param("leaseSeconds", lease.seconds)
            .update()
        return claim
    }
}

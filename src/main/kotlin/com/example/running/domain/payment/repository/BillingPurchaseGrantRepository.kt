package com.example.running.domain.payment.repository

import com.example.running.domain.payment.entity.BillingPurchaseGrant
import com.example.running.domain.payment.entity.QBillingPurchase.Companion.billingPurchase
import com.example.running.domain.payment.entity.QBillingPurchaseGrant
import com.example.running.domain.payment.entity.QBillingPurchaseGrant.Companion.billingPurchaseGrant
import com.example.running.domain.payment.enums.PurchaseStatus
import com.querydsl.jpa.JPAExpressions
import com.querydsl.jpa.impl.JPAQueryFactory
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Query
import org.springframework.stereotype.Repository

interface BillingPurchaseGrantRepository: JpaRepository<BillingPurchaseGrant, Long>, QBillingPurchaseGrantRepository {

    @Query("select g.userItemId from BillingPurchaseGrant g where g.purchaseId = :purchaseId and g.userItemId is not null")
    fun findUserItemIds(purchaseId: Long): List<Long>
}

interface QBillingPurchaseGrantRepository {
    fun findPaidUserItemIds(userId: Long, itemIds: List<Long>): Map<Long, Long>
    fun findRevocableUserItemIds(purchaseId: Long): List<Long>
}

@Repository
class QBillingPurchaseGrantRepositoryImpl(
    private val queryFactory: JPAQueryFactory,
) : QBillingPurchaseGrantRepository {

    override fun findPaidUserItemIds(userId: Long, itemIds: List<Long>): Map<Long, Long> {
        val grant = billingPurchaseGrant
        val paid = QBillingPurchaseGrant("paidGrant")
        val latestIds = JPAExpressions.select(paid.id.max()).from(paid)
            .join(billingPurchase).on(billingPurchase.id.eq(paid.purchaseId))
            .where(billingPurchase.userId.eq(userId), paid.itemId.`in`(itemIds), paid.userItemId.isNotNull)
            .groupBy(paid.itemId)
        return queryFactory.select(grant.itemId, grant.userItemId)
            .from(grant)
            .where(grant.id.`in`(latestIds))
            .fetch().associate { it[grant.itemId]!! to it[grant.userItemId]!! }
    }

    override fun findRevocableUserItemIds(purchaseId: Long): List<Long> {
        val grant = billingPurchaseGrant
        val other = QBillingPurchaseGrant("otherGrant")
        val activeGrant = JPAExpressions.selectOne().from(other)
            .join(billingPurchase).on(billingPurchase.id.eq(other.purchaseId))
            .where(other.userItemId.eq(grant.userItemId), billingPurchase.status.eq(PurchaseStatus.GRANTED))
        return queryFactory.select(grant.userItemId)
            .from(grant)
            .where(grant.purchaseId.eq(purchaseId), grant.userItemId.isNotNull, activeGrant.notExists())
            .fetch()
    }
}

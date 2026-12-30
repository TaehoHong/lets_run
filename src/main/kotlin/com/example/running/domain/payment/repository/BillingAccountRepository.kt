package com.example.running.domain.payment.repository

import com.example.running.domain.payment.entity.BillingAccount
import com.example.running.domain.payment.entity.QBillingAccount.Companion.billingAccount
import com.querydsl.jpa.impl.JPAQueryFactory
import jakarta.persistence.EntityManager
import org.springframework.stereotype.Repository

@Repository
class BillingAccountRepository(
    private val entityManager: EntityManager,
    private val queryFactory: JPAQueryFactory,
) {
    fun findAccountUuid(userId: Long): String? = queryFactory.select(billingAccount.accountUuid)
        .from(billingAccount)
        .where(billingAccount.userId.eq(userId))
        .fetchOne()

    fun findUserIdByAccountUuid(accountUuid: String): Long? = queryFactory.select(billingAccount.userId)
        .from(billingAccount)
        .where(billingAccount.accountUuid.eq(accountUuid))
        .fetchOne()

    fun save(account: BillingAccount) = entityManager.persist(account)
}

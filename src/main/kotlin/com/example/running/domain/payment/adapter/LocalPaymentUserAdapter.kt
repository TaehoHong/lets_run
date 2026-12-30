package com.example.running.domain.payment.adapter

import com.example.running.domain.payment.entity.QBillingAccount.Companion.billingAccount
import com.example.running.domain.payment.exception.InvalidPurchaseException
import com.example.running.domain.payment.port.PaymentUserPort
import com.example.running.domain.user.entity.QUser.Companion.user
import com.example.running.domain.user.repository.UserRepository
import com.querydsl.jpa.impl.JPAQueryFactory
import org.springframework.stereotype.Repository

@Repository
class LocalPaymentUserAdapter(
    private val users: UserRepository,
    private val queryFactory: JPAQueryFactory,
) : PaymentUserPort {
    override fun findActiveAccountUuid(userId: Long): String? =
        queryFactory.select(billingAccount.accountUuid)
            .from(billingAccount)
            .join(user).on(user.id.eq(billingAccount.userId))
            .where(user.id.eq(userId), user.isEnabled.isTrue, user.isDeleted.isFalse)
            .fetchOne()

    override fun lockActiveUser(userId: Long) {
        users.findByIdForUpdate(userId)?.takeIf { it.isEnabled && !it.isDeleted }
            ?: throw InvalidPurchaseException()
    }
}

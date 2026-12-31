package com.example.running.domain.payment.service

import com.example.running.domain.payment.entity.BillingAccount
import com.example.running.domain.payment.exception.InvalidPurchaseException
import com.example.running.domain.payment.exception.StoreUnavailableException
import com.example.running.domain.payment.model.SupporterProducts
import com.example.running.domain.payment.port.PaymentProductCatalog
import com.example.running.domain.payment.port.PaymentUserPort
import com.example.running.domain.payment.repository.BillingAccountRepository
import com.example.running.domain.payment.service.dto.PaymentAccountDto
import com.example.running.domain.payment.service.dto.PaymentEntitlementsDto
import com.example.running.domain.payment.store.StoreVerifierRegistry
import java.util.UUID
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional

@Service
class PaymentAccountService(
    private val users: PaymentUserPort,
    private val accounts: BillingAccountRepository,
    private val products: PaymentProductCatalog,
    private val stores: StoreVerifierRegistry,
) {
    fun getEntitlements(userId: Long) = PaymentEntitlementsDto(products.findOwnedProductCodes(userId))

    @Transactional(isolation = Isolation.READ_COMMITTED)
    fun getOrCreateAccount(userId: Long): PaymentAccountDto {
        val uuid = users.findActiveAccountUuid(userId) ?: createAccount(userId)
        val codes = products.findOwnedProductCodes(userId)
        val owned = codes.toSet()
        val available = products.findAvailableProducts(stores.platforms)
            .filter { SupporterProducts.canOffer(it.productCode, owned) }
        return PaymentAccountDto(uuid, available, codes)
    }

    private fun createAccount(userId: Long): String {
        users.lockActiveUser(userId)
        // 잠금 대기 중 다른 요청이 발급한 UUID를 다시 확인한다.
        accounts.findAccountUuid(userId)?.let { return it }
        if (stores.platforms.isEmpty()) throw StoreUnavailableException()
        return UUID.randomUUID().toString().also { accounts.save(BillingAccount(userId, it)) }
    }

    fun lockOwner(accountUuid: String, expectedUserId: Long?): Long {
        val userId = accounts.findUserIdByAccountUuid(accountUuid) ?: throw InvalidPurchaseException()
        if (expectedUserId != null && expectedUserId != userId) throw InvalidPurchaseException()
        users.lockActiveUser(userId)
        return userId
    }
}

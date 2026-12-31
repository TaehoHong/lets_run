package com.example.running.domain.payment.service

import com.example.running.domain.payment.config.StoreContext
import com.example.running.domain.payment.entity.BillingPurchase
import com.example.running.domain.payment.entity.BillingPurchaseStatusHistory
import com.example.running.domain.payment.enums.ChangeSource
import com.example.running.domain.payment.enums.PurchaseStatus
import com.example.running.domain.payment.enums.StorePlatformCode
import com.example.running.domain.payment.exception.InvalidPurchaseException
import com.example.running.domain.payment.exception.StoreUnavailableException
import com.example.running.domain.payment.model.SupporterProducts
import com.example.running.domain.payment.model.VerifiedPurchase
import com.example.running.domain.payment.port.PaidCurrencyGrant
import com.example.running.domain.payment.port.PaymentProductCatalog
import com.example.running.domain.payment.repository.BillingPurchaseRepository
import com.example.running.domain.payment.repository.BillingPurchaseStatusHistoryRepository
import com.example.running.domain.payment.repository.ClaimedPurchase
import com.example.running.domain.payment.service.dto.PurchaseResultDto
import java.time.Instant
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional

@Service
class PurchaseLedgerService(
    private val accounts: PaymentAccountService,
    private val products: PaymentProductCatalog,
    private val purchases: BillingPurchaseRepository,
    private val history: BillingPurchaseStatusHistoryRepository,
    private val grants: PurchaseGrantService,
    private val currency: PaidCurrencyGrant,
    private val store: StoreContext,
    private val cipher: PaymentTokenCipher,
) {
    data class PurchaseReceipt(
        val id: Long,
        val result: PurchaseResultDto,
        val version: Long,
        val retryCount: Int,
        val needsAcknowledgement: Boolean,
    )

    fun findVersion(platform: StorePlatformCode, key: String) =
        purchases.findVersionByKeyHash(platform, cipher.hash(key))

    @Transactional(isolation = Isolation.READ_COMMITTED, rollbackFor = [Exception::class])
    fun recordVerifiedPurchase(
        expectedUserId: Long?,
        platform: StorePlatformCode,
        verified: VerifiedPurchase,
        source: ChangeSource,
        observedVersion: Long?,
        requiresAcknowledgement: Boolean,
    ): PurchaseReceipt {
        val userId = accounts.lockOwner(verified.accountUuid, expectedUserId)
        val mapping = products.findMapping(platform, verified.sku) ?: throw InvalidPurchaseException()
        val hash = cipher.hash(verified.key)
        val current = purchases.findByKeyHash(platform, hash)
        if (current != null && (current.userId != userId || current.storeSku != verified.sku)) {
            throw InvalidPurchaseException()
        }
        val previous = current?.status
        val alreadyGranted = current?.grantedDatetime != null
        val status = if (verified.status == PurchaseStatus.CANCELED && alreadyGranted) {
            PurchaseStatus.REVOKED
        } else verified.status
        val amount = if (current == null) mapping.paidCurrencyAmount else current.paidCurrencyAmount
        val consumable = amount != null
        if (platform == StorePlatformCode.APP_STORE && verified.isConsumable != consumable) {
            throw InvalidPurchaseException()
        }
        if (verified.consumed && (!consumable || !alreadyGranted)) throw InvalidPurchaseException()
        if (current == null && consumable && products.findItemIds(mapping.productId).isNotEmpty()) {
            throw InvalidPurchaseException()
        }
        val result = PurchaseResultDto(mapping.productCode, status, consumable)

        // 외부 조회 중 다른 요청이 갱신한 거래는 이전 응답으로 덮어쓰지 않는다.
        if (current?.version != observedVersion) {
            if (current == null || current.status != status) throw StoreUnavailableException()
            return PurchaseReceipt(current.id, result, current.version, current.retryCount, false)
        }
        if (previous != null && status == PurchaseStatus.PENDING && previous != status) {
            throw StoreUnavailableException()
        }

        // 최초 지급 요청이 승인을 맡고, 미완료 거래는 선점한 대사 작업만 재시도한다.
        if (requiresAcknowledgement && source != ChangeSource.RECONCILIATION &&
            status == PurchaseStatus.GRANTED && current?.status == PurchaseStatus.GRANTED &&
            current.acknowledgedDatetime == null && current.nextRetryDatetime != null &&
            !current.isAcknowledgedByStore(verified)) {
            return PurchaseReceipt(current.id, result, current.version, current.retryCount, false)
        }

        // 첫 지급만 스토어 결제 시각 기준으로 검사한다. 단품 환불로 기존 의상의 복원을 막지 않는다.
        if (mapping.productCode == SupporterProducts.UPGRADE && status == PurchaseStatus.GRANTED && !alreadyGranted) {
            val purchasedAt = verified.purchasedAt ?: throw InvalidPurchaseException()
            if (!products.wasPurchasedBy(userId, SupporterProducts.AD_REMOVAL, purchasedAt)) {
                throw InvalidPurchaseException()
            }
        }

        val now = Instant.now()
        val purchase = current ?: BillingPurchase(
            userId = userId, platformId = mapping.platformId, environment = store.environment(platform),
            appId = store.appId, storeSku = verified.sku, purchaseKeyHash = hash,
            purchaseKeyEncrypted = cipher.encrypt(verified.key, purchaseKeyContext(hash)),
            status = status, lastVerifiedDatetime = now, paidCurrencyAmount = amount
        )
        purchase.applyVerification(verified, status, source, now)
        val needsAcknowledgement = requiresAcknowledgement && status == PurchaseStatus.GRANTED &&
            purchase.acknowledgedDatetime == null
        val retryBase = if (needsAcknowledgement) purchases.databaseTime() else now
        purchase.nextRetryDatetime = PurchaseRetryPolicy.nextCheck(retryBase, status, needsAcknowledgement)
        if (!needsAcknowledgement) purchase.retryCount = 0
        if (current == null) purchases.save(purchase)
        // 회수 가능 여부를 조회할 때 변경된 상태가 보이고, 승인에는 커밋할 버전을 전달한다.
        purchases.flush()

        if (previous != status) {
            recordStatusChange(purchase, mapping.productId, source, alreadyGranted)
        }
        return PurchaseReceipt(purchase.id, result, purchase.version, purchase.retryCount, needsAcknowledgement)
    }

    private fun recordStatusChange(
        purchase: BillingPurchase,
        productId: Long,
        source: ChangeSource,
        alreadyGranted: Boolean,
    ) {
        history.save(BillingPurchaseStatusHistory(
            purchaseId = purchase.id, status = purchase.status, changeSource = source,
            eventDatetime = purchase.lastVerifiedDatetime
        ))
        val amount = purchase.paidCurrencyAmount
        if (amount != null) {
            when (purchase.status) {
                PurchaseStatus.GRANTED -> if (alreadyGranted) currency.restore(purchase.userId, purchase.id)
                    else currency.charge(purchase.userId, purchase.id, amount)
                PurchaseStatus.REVOKED -> if (alreadyGranted) currency.refund(purchase.userId, purchase.id)
                PurchaseStatus.CANCELED, PurchaseStatus.PENDING -> Unit
            }
            return
        }
        when (purchase.status) {
            PurchaseStatus.GRANTED -> {
                if (alreadyGranted) grants.restore(purchase.userId, purchase.id)
                else grants.grant(purchase.userId, purchase.id, productId)
            }
            PurchaseStatus.REVOKED -> grants.revoke(purchase.userId, purchase.id)
            PurchaseStatus.CANCELED, PurchaseStatus.PENDING -> Unit
        }
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    fun claimNextPurchase(platform: StorePlatformCode) =
        purchases.claimNextDuePurchase(platform, PurchaseRetryPolicy.lease)

    fun decryptPurchaseKey(claim: ClaimedPurchase) =
        cipher.decrypt(claim.purchaseKeyEncrypted, purchaseKeyContext(claim.purchaseKeyHash))

    fun markAcknowledged(receipt: PurchaseReceipt) {
        val now = Instant.now()
        purchases.markAcknowledged(receipt.id, receipt.version, now, now.plus(PurchaseRetryPolicy.grantedInterval))
    }

    fun reschedule(id: Long, version: Long, retryCount: Int) {
        purchases.rescheduleAfterFailure(id, version, PurchaseRetryPolicy.purchaseRetryDelay(retryCount).seconds)
    }
}

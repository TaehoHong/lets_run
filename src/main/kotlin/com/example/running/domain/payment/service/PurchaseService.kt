package com.example.running.domain.payment.service

import com.example.running.domain.payment.enums.ChangeSource
import com.example.running.domain.payment.enums.StorePlatformCode
import com.example.running.domain.payment.exception.InvalidPurchaseException
import com.example.running.domain.payment.model.VerifiedPurchase
import com.example.running.domain.payment.service.PurchaseLedgerService.PurchaseReceipt
import com.example.running.domain.payment.store.PurchaseAcknowledger
import com.example.running.domain.payment.store.StoreVerifier
import com.example.running.domain.payment.store.StoreVerifierRegistry
import io.github.oshai.kotlinlogging.KotlinLogging
import org.springframework.stereotype.Service

private const val MAX_PROOF_LENGTH = 4096

@Service
class PurchaseService(
    private val stores: StoreVerifierRegistry,
    private val ledger: PurchaseLedgerService,
) {
    private val log = KotlinLogging.logger {}

    fun verifyAndRecord(
        userId: Long?,
        platform: StorePlatformCode,
        proof: String,
        sku: String?,
        source: ChangeSource,
    ): PurchaseReceipt {
        if (proof.isBlank() || proof.length > MAX_PROOF_LENGTH) throw InvalidPurchaseException()
        val verifier = stores.get(platform)
        val version = ledger.findVersion(platform, proof)
        val purchase = verifier.verify(proof)
        if (sku != null && purchase.sku != sku) throw InvalidPurchaseException()
        if (purchase.key == proof) return recordAndAcknowledge(userId, verifier, purchase, source, version)

        // 복원 거래의 키가 다르면 원거래를 다시 조회하기 직전의 버전을 사용한다.
        val originalVersion = ledger.findVersion(platform, purchase.key)
        val original = verifier.verify(purchase.key)
        if (original.key != purchase.key || original.sku != purchase.sku || original.accountUuid != purchase.accountUuid) {
            throw InvalidPurchaseException()
        }
        return recordAndAcknowledge(userId, verifier, original.copy(transactionId = purchase.transactionId),
            source, originalVersion)
    }

    fun reconcileNextPurchase(platform: StorePlatformCode): Boolean {
        val verifier = stores.get(platform)
        val claimed = ledger.claimNextPurchase(platform) ?: return false
        try {
            val proof = ledger.decryptPurchaseKey(claimed)
            val purchase = verifier.verify(proof)
            if (purchase.key != proof || purchase.sku != claimed.storeSku) throw InvalidPurchaseException()
            recordAndAcknowledge(null, verifier, purchase, ChangeSource.RECONCILIATION, claimed.version)
        } catch (_: Exception) {
            ledger.reschedule(claimed.id, claimed.version, claimed.retryCount)
            log.warn { "Payment reconciliation failed, purchaseId=${claimed.id}" }
        }
        return true
    }

    private fun recordAndAcknowledge(
        userId: Long?,
        verifier: StoreVerifier,
        purchase: VerifiedPurchase,
        source: ChangeSource,
        version: Long?,
    ): PurchaseReceipt {
        val acknowledger = verifier as? PurchaseAcknowledger
        val receipt = ledger.recordVerifiedPurchase(
            userId, verifier.platform, purchase, source, version, requiresAcknowledgement = acknowledger != null
        )
        if (acknowledger == null || !receipt.needsAcknowledgement) return receipt

        try {
            if (receipt.result.isConsumable) acknowledger.consume(purchase.sku, purchase.key)
            else acknowledger.acknowledge(purchase.sku, purchase.key)
            ledger.markAcknowledged(receipt)
        } catch (_: Exception) {
            ledger.reschedule(receipt.id, receipt.version, receipt.retryCount)
            log.warn { "Purchase acknowledgement pending, purchaseId=${receipt.id}" }
        }
        return receipt
    }
}

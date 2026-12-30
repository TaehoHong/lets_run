package com.example.running.domain.payment.service

import com.example.running.domain.payment.entity.BillingPurchaseGrant
import com.example.running.domain.payment.port.PaymentProductCatalog
import com.example.running.domain.payment.port.PurchaseInventory
import com.example.running.domain.payment.repository.BillingPurchaseGrantRepository
import java.time.Instant
import org.springframework.stereotype.Service

@Service
class PurchaseGrantService(
    private val products: PaymentProductCatalog,
    private val grants: BillingPurchaseGrantRepository,
    private val inventory: PurchaseInventory,
) {
    fun grant(userId: Long, purchaseId: Long, productId: Long) {
        val itemIds = products.findItemIds(productId)
        if (itemIds.isEmpty()) return

        val paid = grants.findPaidUserItemIds(userId, itemIds)
        val owned = inventory.findPermanentItemIds(userId, itemIds)
        val missing = itemIds.filterNot { it in paid || it in owned }
        val created = if (missing.isEmpty()) emptyMap() else inventory.grant(userId, missing)

        // 결제로 생성한 보유 행은 공유하고, 기존 영구 보유분은 회수 대상에서 제외한다.
        val now = Instant.now()
        grants.saveAll(itemIds.map { itemId ->
            BillingPurchaseGrant(purchaseId = purchaseId, itemId = itemId,
                userItemId = paid[itemId] ?: created[itemId], grantedDatetime = now)
        })
        val disabled = paid.mapNotNull { (itemId, userItemId) -> userItemId.takeUnless { itemId in owned } }
        if (disabled.isNotEmpty()) inventory.restore(userId, disabled)
    }

    fun restore(userId: Long, purchaseId: Long) {
        val ids = grants.findUserItemIds(purchaseId)
        if (ids.isNotEmpty()) inventory.restore(userId, ids)
    }

    fun revoke(userId: Long, purchaseId: Long) {
        val ids = grants.findRevocableUserItemIds(purchaseId)
        if (ids.isNotEmpty()) inventory.revoke(userId, ids)
    }
}

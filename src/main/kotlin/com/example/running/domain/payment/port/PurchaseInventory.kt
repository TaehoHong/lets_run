package com.example.running.domain.payment.port

interface PurchaseInventory {
    fun findPermanentItemIds(userId: Long, itemIds: List<Long>): Set<Long>
    fun grant(userId: Long, itemIds: List<Long>): Map<Long, Long>
    fun restore(userId: Long, userItemIds: List<Long>)
    fun revoke(userId: Long, userItemIds: List<Long>)
}

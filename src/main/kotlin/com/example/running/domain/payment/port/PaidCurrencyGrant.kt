package com.example.running.domain.payment.port

interface PaidCurrencyGrant {
    fun charge(userId: Long, purchaseId: Long, amount: Int)
    fun refund(userId: Long, purchaseId: Long)
    fun restore(userId: Long, purchaseId: Long)
}

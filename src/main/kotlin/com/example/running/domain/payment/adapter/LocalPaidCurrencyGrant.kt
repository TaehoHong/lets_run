package com.example.running.domain.payment.adapter

import com.example.running.domain.payment.port.PaidCurrencyGrant
import com.example.running.domain.wallet.service.PaidCurrencyService
import org.springframework.stereotype.Component

@Component
class LocalPaidCurrencyGrant(private val currency: PaidCurrencyService) : PaidCurrencyGrant {
    override fun charge(userId: Long, purchaseId: Long, amount: Int) = currency.charge(userId, purchaseId, amount)
    override fun refund(userId: Long, purchaseId: Long) = currency.reverse(userId, purchaseId, refund = true)
    override fun restore(userId: Long, purchaseId: Long) = currency.reverse(userId, purchaseId, refund = false)
}

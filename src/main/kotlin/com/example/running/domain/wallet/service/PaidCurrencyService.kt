package com.example.running.domain.wallet.service

import com.example.running.domain.wallet.entity.PaidCurrencyHistory
import com.example.running.domain.wallet.enums.PaidCurrencyChangeType.*
import com.example.running.domain.wallet.repository.PaidCurrencyHistoryRepository
import com.example.running.exception.ApiException
import org.springframework.http.HttpStatus
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional

// 결제 검증과 아이템 구매가 동일한 회원 잠금을 먼저 획득한다.
@Service
@Transactional(propagation = Propagation.MANDATORY)
class PaidCurrencyService(private val history: PaidCurrencyHistoryRepository) {

    @Transactional(readOnly = true)
    fun balance(userId: Long): Long = history.findFirstByUserIdOrderByIdDesc(userId)?.balance ?: 0L

    fun spend(userId: Long, pricesByUserItemId: Map<Long, Int>) {
        var remaining = balance(userId)
        val entries = pricesByUserItemId.map { (userItemId, price) ->
            require(price > 0)
            if (remaining < price) throw ApiException("유료 재화가 부족합니다.", HttpStatus.BAD_REQUEST)
            remaining -= price
            PaidCurrencyHistory(userId = userId, changeType = PURCHASE, amount = -price.toLong(),
                balance = remaining, userItemId = userItemId)
        }
        history.saveAll(entries)
    }

    fun charge(userId: Long, purchaseId: Long, amount: Int) {
        require(amount > 0)
        if (history.findFirstByPurchaseIdOrderByIdDesc(purchaseId) != null) return
        history.save(PaidCurrencyHistory(userId = userId, changeType = CHARGE, amount = amount.toLong(),
            balance = Math.addExact(balance(userId), amount.toLong()), purchaseId = purchaseId))
    }

    fun reverse(userId: Long, purchaseId: Long, refund: Boolean) {
        val last = checkNotNull(history.findFirstByPurchaseIdOrderByIdDesc(purchaseId))
        check(last.userId == userId)
        if ((last.changeType == REFUND) == refund) return
        // 충전 뒤 판매 구성이 바뀌어도 원거래 수량만 되돌린다.
        val delta = -last.amount
        history.save(PaidCurrencyHistory(userId = userId, changeType = if (refund) REFUND else RESTORE,
            amount = delta, balance = Math.addExact(balance(userId), delta), purchaseId = purchaseId))
    }
}

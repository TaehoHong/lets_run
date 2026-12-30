package com.example.running.domain.wallet.repository

import com.example.running.domain.wallet.entity.PaidCurrencyHistory
import org.springframework.data.jpa.repository.JpaRepository

interface PaidCurrencyHistoryRepository : JpaRepository<PaidCurrencyHistory, Long> {
    fun findFirstByUserIdOrderByIdDesc(userId: Long): PaidCurrencyHistory?
    fun findFirstByPurchaseIdOrderByIdDesc(purchaseId: Long): PaidCurrencyHistory?
}

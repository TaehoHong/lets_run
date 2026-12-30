package com.example.running.domain.payment.repository

import com.example.running.domain.payment.entity.BillingPurchaseStatusHistory
import org.springframework.data.jpa.repository.JpaRepository

interface BillingPurchaseStatusHistoryRepository: JpaRepository<BillingPurchaseStatusHistory, Long>

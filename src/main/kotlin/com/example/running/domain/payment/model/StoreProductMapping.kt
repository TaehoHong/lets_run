package com.example.running.domain.payment.model

data class StoreProductMapping(
    val platformId: Int,
    val productId: Long,
    val productCode: String,
    val paidCurrencyAmount: Int? = null,
)

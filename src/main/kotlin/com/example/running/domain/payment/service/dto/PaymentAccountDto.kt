package com.example.running.domain.payment.service.dto

import com.example.running.domain.payment.enums.StorePlatformCode

data class PaymentAccountDto(
    val accountUuid: String,
    val products: List<AvailableStoreProductDto>,
    val ownedProductCodes: List<String>,
)

data class AvailableStoreProductDto(
    val platform: StorePlatformCode,
    val storeSku: String,
    val productCode: String,
    val name: String,
    val itemIds: List<Long>,
    val paidCurrencyAmount: Int? = null,
)

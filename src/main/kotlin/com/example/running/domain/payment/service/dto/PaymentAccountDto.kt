package com.example.running.domain.payment.service.dto

import com.example.running.domain.payment.enums.StorePlatformCode
import com.example.running.domain.payment.model.SupporterProducts
import com.fasterxml.jackson.annotation.JsonProperty

data class PaymentEntitlementsDto(val ownedProductCodes: List<String>) {
    @get:JsonProperty("isAdFree")
    val isAdFree = SupporterProducts.isAdFree(ownedProductCodes)
}

data class PaymentAccountDto(
    val accountUuid: String,
    val products: List<AvailableStoreProductDto>,
    val ownedProductCodes: List<String>,
) {
    @get:JsonProperty("isAdFree")
    val isAdFree = SupporterProducts.isAdFree(ownedProductCodes)
}

data class AvailableStoreProductDto(
    val platform: StorePlatformCode,
    val storeSku: String,
    val productCode: String,
    val name: String,
    val itemIds: List<Long>,
    val paidCurrencyAmount: Int? = null,
)

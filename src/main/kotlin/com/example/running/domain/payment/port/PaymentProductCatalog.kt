package com.example.running.domain.payment.port

import com.example.running.domain.payment.enums.StorePlatformCode
import com.example.running.domain.payment.model.StoreProductMapping
import com.example.running.domain.payment.service.dto.AvailableStoreProductDto
import java.time.Instant

interface PaymentProductCatalog {
    fun findAvailableProducts(platforms: Set<StorePlatformCode>): List<AvailableStoreProductDto>
    fun findOwnedProductCodes(userId: Long): List<String>
    fun wasPurchasedBy(userId: Long, productCode: String, at: Instant): Boolean
    fun findMapping(platform: StorePlatformCode, sku: String): StoreProductMapping?
    fun findItemIds(productId: Long): List<Long>
}

package com.example.running.domain.avatar.controller.dto

import com.example.running.domain.avatar.enums.ItemPaymentMethod

class PurchaseItemRequest(
    val itemIds: List<Long>? = null,
    val items: List<ItemPaymentRequest>? = null,
)

data class ItemPaymentRequest(
    val itemId: Long,
    val paymentMethod: ItemPaymentMethod?,
    val price: Int,
)

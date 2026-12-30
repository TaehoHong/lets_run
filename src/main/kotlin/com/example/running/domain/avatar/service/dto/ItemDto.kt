package com.example.running.domain.avatar.service.dto

import com.example.running.domain.avatar.enums.ItemPurchaseMethod
import com.example.running.domain.avatar.controller.dto.ItemTier

class ItemDto (
    val id: Long,
    val itemTypeDto: ItemTypeDto,
    val name: String,
    val filePath: String,
    val unityFilePath: String,
    val point: Int,
    val isOwnedByUser: Boolean,
    val displayName: String,
    val description: String?,
    val tier: ItemTier,
    val catalogNumber: String,
    val isFree: Boolean,
    val purchaseMethod: ItemPurchaseMethod? = null,
    val paidCurrencyPrice: Int? = null,
)

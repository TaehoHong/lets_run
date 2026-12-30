package com.example.running.domain.avatar.controller.dto

import com.example.running.domain.avatar.enums.ItemPurchaseMethod
import com.example.running.domain.avatar.service.dto.ItemDto

class ItemSearchRequest(
    val cursor: Long? = null,
    val itemTypeId: Short? = null,
    val excludeMyItems: Boolean = false,
    val size: Int = 30,
    val language: String? = null,
    val ownership: ItemOwnership? = null,
    val tier: ItemTier? = null,
    val sort: ItemSort = ItemSort.DEFAULT,
    val direction: SortDirection = SortDirection.ASC,
    val itemType: Short? = null,
)

enum class ItemOwnership { ALL, OWNED, UNOWNED }
enum class ItemTier { COMMON, RARE, EPIC, LEGENDARY }
enum class ItemSort { DEFAULT, TIER, PRICE }
enum class SortDirection { ASC, DESC }

class ItemSearchResponse(
    val id: Long,
    val itemType: ItemTypeResponse,
    val name: String,
    val filePath: String,
    val unityFilePath: String,
    val point: Int,
    val displayName: String,
    val description: String?,
    val tier: ItemTier,
    val catalogNumber: String,
    val isFree: Boolean,
    val purchaseMethod: ItemPurchaseMethod? = null,
    val paidCurrencyPrice: Int? = null,
    val isOwned: Boolean = false,
) {
    constructor(item: ItemDto): this(
        id = item.id,
        name = item.name,
        filePath = item.filePath,
        unityFilePath = item.unityFilePath,
        itemType = ItemTypeResponse(item.itemTypeDto),
        point = item.point,
        displayName = item.displayName,
        description = item.description,
        tier = item.tier,
        catalogNumber = item.catalogNumber,
        isFree = item.isFree,
        purchaseMethod = item.purchaseMethod,
        paidCurrencyPrice = item.paidCurrencyPrice,
        isOwned = item.isOwnedByUser
    )
}

data class ItemCatalogProgressResponse(
    val totalCount: Long,
    val ownedCount: Long,
    val byItemType: List<ItemCatalogTypeProgressResponse>,
)

data class ItemCatalogTypeProgressResponse(
    val itemType: ItemTypeResponse,
    val totalCount: Long,
    val ownedCount: Long,
)

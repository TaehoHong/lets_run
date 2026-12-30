package com.example.running.domain.avatar.service

import com.example.running.domain.avatar.controller.dto.ItemSearchRequest
import com.example.running.domain.avatar.controller.dto.ItemCatalogProgressResponse
import com.example.running.domain.avatar.entity.Item
import com.example.running.domain.avatar.repository.ItemCatalogRepository
import com.example.running.domain.avatar.repository.ItemRepository
import com.example.running.domain.avatar.service.dto.ItemDto
import com.example.running.domain.common.dto.CursorResult
import com.example.running.exception.ApiException
import io.github.oshai.kotlinlogging.KotlinLogging
import org.springframework.http.HttpStatus
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class ItemService(
    private val itemRepository: ItemRepository,
    private val catalogRepository: ItemCatalogRepository,
) {
    private val log = KotlinLogging.logger {}

    @Transactional(readOnly = true)
    fun getDressingItemPage(userId: Long, request: ItemSearchRequest) =
        itemPage(userId, request, forDressing = true)

    @Transactional(readOnly = true)
    fun getCatalogItemPage(userId: Long, request: ItemSearchRequest) =
        itemPage(userId, request, forDressing = false)

    private fun itemPage(userId: Long, request: ItemSearchRequest, forDressing: Boolean): CursorResult<ItemDto> {
        if (request.size <= 0) {
            throw ApiException("Size must be positive", HttpStatus.BAD_REQUEST)
        }
        val rows = catalogRepository.findItems(userId, request, forDressing)
        val content = rows.take(request.size)
        return CursorResult(content, content.lastOrNull()?.id, rows.size > request.size)
    }

    @Transactional(readOnly = true)
    fun getCatalogProgress(userId: Long): ItemCatalogProgressResponse {
        val byItemType = catalogRepository.countByItemType(userId)
        return ItemCatalogProgressResponse(
            totalCount = byItemType.sumOf { it.totalCount },
            ownedCount = byItemType.sumOf { it.ownedCount },
            byItemType = byItemType,
        )
    }

    @Transactional(readOnly = true)
    fun getById(id: Long): Item {
        return itemRepository.findById(id)
            .orElseThrow { RuntimeException("아이템을 찾을 수 없습니다.") }
    }

    @Transactional(readOnly = true)
    fun getPurchasableItems(ids: List<Long>): List<Item> {
        val requested = ids.toSet()
        if (requested.isEmpty()) throw ApiException("구매할 아이템이 없습니다.", HttpStatus.BAD_REQUEST)
        val items = itemRepository.findActiveForPurchase(requested)
        if (items.map { it.id }.toSet() != requested) {
            throw ApiException("구매할 수 없는 아이템입니다.", HttpStatus.BAD_REQUEST)
        }
        return items
    }

    @Transactional(readOnly = true)
    fun getAllItemTypeId(ids: List<Long>): List<Short> {
        return itemRepository.findAllItemTypeIdByIdIn(ids)
    }

    fun getDefaultItems(): List<Item> {
        val candidates = itemRepository.findActiveDefaults().groupBy { it.itemType.id.toInt() }
        val legacy = mapOf(1 to "Normal_Hair9", 2 to "New_Cloth_10", 3 to "New_Pant_02")
        return (legacy.keys + candidates.keys).mapNotNull { type ->
            val items = candidates[type].orEmpty()
            items.singleOrNull() ?: items.singleOrNull { it.name == legacy[type] }.also { chosen ->
                log.warn { "Default equipment for type $type has ${items.size} active candidates, selected id=${chosen?.id}" }
            }
        }
    }
}

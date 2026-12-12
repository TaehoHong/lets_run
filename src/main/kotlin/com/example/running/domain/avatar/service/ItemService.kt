package com.example.running.domain.avatar.service

import com.example.running.domain.avatar.controller.dto.ItemSearchRequest
import com.example.running.domain.avatar.controller.dto.ItemCatalogProgressResponse
import com.example.running.domain.avatar.entity.Item
import com.example.running.domain.avatar.repository.ItemCatalogRepository
import com.example.running.domain.avatar.repository.ItemRepository
import com.example.running.domain.avatar.service.dto.ItemDto
import com.example.running.domain.common.dto.CursorResult
import com.example.running.exception.ApiException
import org.springframework.http.HttpStatus
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class ItemService(
    private val itemRepository: ItemRepository,
    private val catalogRepository: ItemCatalogRepository,
) {

    @Transactional(readOnly = true)
    fun getItemDtoPage(userId: Long, itemSearchRequest: ItemSearchRequest): CursorResult<ItemDto> {
        if (itemSearchRequest.size <= 0) {
            throw ApiException("Size must be positive", HttpStatus.BAD_REQUEST)
        }
        val rows = catalogRepository.findItems(userId, itemSearchRequest)
        val content = rows.take(itemSearchRequest.size)
        return CursorResult(content, content.lastOrNull()?.id, rows.size > itemSearchRequest.size)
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

    fun getAllByNames(names: List<String>): List<Item> {
        return itemRepository.findAllByNameIn(names)
    }
}

package com.example.running.domain.avatar.service

import com.example.running.domain.avatar.AvatarAssets
import com.example.running.domain.avatar.entity.Item
import com.example.running.domain.avatar.entity.UserItem
import com.example.running.domain.avatar.repository.UserItemRepository
import com.example.running.utils.ifNotEmpty
import com.example.running.exception.ApiException
import org.springframework.http.HttpStatus
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional

@Service
class UserItemService(
    private val itemService: ItemService,
    private val userItemRepository: UserItemRepository,
) {

    private val defaultItemNames = listOf("New_Pant_02", "New_Cloth_10", "Normal_Hair9", AvatarAssets.DEFAULT_SHOE)

    @Transactional(propagation = Propagation.MANDATORY)
    fun lockAndCheckPurchase(userId: Long, itemIds: List<Long>) {
        userItemRepository.lockBuyer(userId) ?: throw ApiException("User not found", HttpStatus.NOT_FOUND)
        userItemRepository.findAllItemIdByUserIdAndItemIds(userId, itemIds)
            .ifNotEmpty { throw ApiException("이미 보유한 아이템입니다.", HttpStatus.CONFLICT) }
    }

    @Transactional(rollbackFor = [Exception::class])
    fun saveAll(userId: Long, items: List<Item>): List<UserItem> {

        return items.map {
            UserItem(userId = userId, item = it)
        }.let {
            userItemRepository.saveAll(it)
        }
    }

    @Transactional(readOnly = true)
    fun getAllByItemIds(userId: Long, itemIds: List<Long>): List<UserItem> {
        return userItemRepository.findOwnedItems(userId, itemIds)
    }

    @Transactional(rollbackFor = [Exception::class])
    fun createDefault(userId: Long): List<UserItem> {
        return itemService.getAllByNames(defaultItemNames)
            .filter { it.active }
            .map { UserItem(userId = userId, item = it) }
            .let {
                userItemRepository.saveAll(it)
            }
    }
}
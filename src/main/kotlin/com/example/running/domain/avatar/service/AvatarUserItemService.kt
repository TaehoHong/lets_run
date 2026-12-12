package com.example.running.domain.avatar.service

import com.example.running.domain.avatar.entity.AvatarUserItem
import com.example.running.domain.avatar.repository.AvatarUserItemQueryRepository
import com.example.running.domain.avatar.repository.AvatarUserItemRepository
import com.example.running.exception.ApiException
import org.springframework.http.HttpStatus
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class AvatarUserItemService(
    private val userItemService: UserItemService,
    private val avatarUserItemRepository: AvatarUserItemRepository,
    private val avatarUserItemQueryRepository: AvatarUserItemQueryRepository
) {

    @Transactional(readOnly = true)
    fun getAllByAvatarId(avatarId: Long): List<AvatarUserItem> {
        return avatarUserItemQueryRepository.findAllByAvatarId(avatarId)
    }

    @Transactional(rollbackFor = [Exception::class])
    fun deleteAllByAvatarId(avatarId: Long) {
        avatarUserItemRepository.deleteAllByAvatarId(avatarId)
    }

    @Transactional(rollbackFor = [Exception::class])
    fun deleteAllByAvatarIdAndItemTypeIds(avatarId: Long, itemTypeIds: List<Short>) {
        avatarUserItemQueryRepository.findAllIdsByAvatarIdAndItemTypeIds(avatarId, itemTypeIds)
            .let { avatarUserItemRepository.deleteAllByIdInBatch(it) }
    }

    @Transactional(rollbackFor = [Exception::class])
    fun saveAll(userId: Long, avatarId: Long, itemIds: List<Long>) {
        if (itemIds.isEmpty()) return
        val owned = userItemService.getAllByItemIds(userId, itemIds)
        if (owned.map { it.item.id }.toSet() != itemIds.toSet()) {
            throw ApiException("보유하지 않은 아이템이 존재합니다.", HttpStatus.BAD_REQUEST)
        }
        val slots = owned.map { it.item.itemType.id }.toSet()
        if (slots.size != itemIds.size || slots.size != owned.size) {
            throw ApiException("중복된 타입이 존재합니다.", HttpStatus.BAD_REQUEST)
        }
        avatarUserItemRepository.saveAll(owned.map { AvatarUserItem(avatarId, it) })
    }

    @Transactional(rollbackFor = [Exception::class])
    fun deleteByAvatarIdAndItemId(avatarId: Long, itemId: Long) {
        avatarUserItemQueryRepository.findIdByAvatarIdAndItemId(avatarId, itemId)
            ?.let {
                avatarUserItemRepository.deleteById(it)
            }
    }

    @Transactional(rollbackFor = [Exception::class])
    fun createDefault(userId: Long, avatarId: Long) {
        userItemService.createDefault(userId)
            .map { AvatarUserItem(avatarId, it) }
            .let { avatarUserItemRepository.saveAll(it) }
    }
}
package com.example.running.domain.avatar.service

import com.example.running.domain.avatar.AvatarAssets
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
        if (!AvatarAssets.legacy) {
            avatarUserItemRepository.deleteAllByAvatarId(avatarId)
            return
        }
        // Legacy PUTs omit slots that the client cannot render.
        val visible = getAllByAvatarId(avatarId).filterNot { AvatarAssets.hidden(it.userItem.item.name) }
        avatarUserItemRepository.deleteAll(visible)
    }

    @Transactional(rollbackFor = [Exception::class])
    fun deleteAllByAvatarIdAndItemTypeIds(avatarId: Long, itemTypeIds: List<Short>) {
        if (AvatarAssets.legacy) {
            val visible = getAllByAvatarId(avatarId).filter {
                it.userItem.item.itemType.id in itemTypeIds && !AvatarAssets.hidden(it.userItem.item.name)
            }
            avatarUserItemRepository.deleteAll(visible)
            return
        }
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
        if (owned.any { AvatarAssets.hidden(it.item.name) }) {
            throw ApiException("앱 업데이트가 필요한 아이템입니다.", HttpStatus.BAD_REQUEST)
        }
        checkVisibleSlots(avatarId, slots)
        avatarUserItemRepository.saveAll(owned.map { AvatarUserItem(avatarId, it) })
    }

    private fun checkVisibleSlots(avatarId: Long, slots: Collection<Short>) {
        if (AvatarAssets.legacy && getAllByAvatarId(avatarId).any {
            AvatarAssets.hidden(it.userItem.item.name) && it.userItem.item.itemType.id in slots
        }) {
            throw ApiException("앱 업데이트 후 착장을 변경해 주세요.", HttpStatus.CONFLICT)
        }
    }

    @Transactional(rollbackFor = [Exception::class])
    fun deleteByAvatarIdAndItemId(avatarId: Long, itemId: Long) {
        if (AvatarAssets.legacy && getAllByAvatarId(avatarId).any {
            it.userItem.item.id == itemId && AvatarAssets.hidden(it.userItem.item.name)
        }) return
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
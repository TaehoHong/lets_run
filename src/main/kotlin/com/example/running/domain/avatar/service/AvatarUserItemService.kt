package com.example.running.domain.avatar.service

import com.example.running.domain.avatar.AvatarAssets
import com.example.running.domain.avatar.controller.dto.ItemOwnership
import com.example.running.domain.avatar.controller.dto.ItemSearchRequest
import com.example.running.domain.avatar.entity.AvatarUserItem
import com.example.running.domain.avatar.entity.ItemType
import com.example.running.domain.avatar.entity.UserItem
import com.example.running.domain.avatar.repository.AvatarUserItemQueryRepository
import com.example.running.domain.avatar.repository.AvatarUserItemRepository
import com.example.running.domain.avatar.repository.ItemCatalogRepository
import com.example.running.domain.avatar.service.dto.ExpiredSlot
import com.example.running.exception.ApiException
import org.springframework.http.HttpStatus
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Duration
import java.time.OffsetDateTime

@Service
class AvatarUserItemService(
    private val userItemService: UserItemService,
    private val catalog: ItemCatalogRepository,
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
        val visible = avatarUserItemQueryRepository.findAllByAvatarId(avatarId, includeInvalid = true)
            .filterNot { AvatarAssets.hidden(it.userItem.item.name) }
        avatarUserItemRepository.deleteAll(visible)
    }

    @Transactional(rollbackFor = [Exception::class])
    fun deleteAllByAvatarIdAndItemTypeIds(avatarId: Long, itemTypeIds: List<Short>) {
        if (AvatarAssets.legacy) {
            val visible = avatarUserItemQueryRepository.findAllByAvatarId(avatarId, includeInvalid = true)
                .filter { it.userItem.item.itemType.id in itemTypeIds && !AvatarAssets.hidden(it.userItem.item.name) }
            avatarUserItemRepository.deleteAll(visible)
            return
        }
        avatarUserItemQueryRepository.findAllIdsByAvatarIdAndItemTypeIds(avatarId, itemTypeIds)
            .let { avatarUserItemRepository.deleteAllByIdInBatch(it) }
    }

    @Transactional(rollbackFor = [Exception::class])
    fun saveAll(userId: Long, avatarId: Long, itemIds: List<Long>, replace: Boolean = false): List<ExpiredSlot> {
        val owned = if (itemIds.isEmpty()) emptyList() else userItemService.getAllByItemIds(userId, itemIds)
        val missing = itemIds.toSet() - owned.map { it.item.id }.toSet()
        // Only a full snapshot can carry forward a previously equipped invalid grant.
        val previous = if (replace && missing.isNotEmpty()) {
            visibleEquipment(avatarId).map { it.userItem }.filter { it.item.id in missing }
        } else emptyList()
        if (previous.map { it.item.id }.toSet() != missing) {
            throw ApiException("보유하지 않은 아이템이 존재합니다.", HttpStatus.BAD_REQUEST)
        }
        val slots = (owned + previous).map { it.item.itemType.id }.toSet()
        if (ItemType.BACKGROUND_ID in slots) {
            throw ApiException("배경은 아바타에 착용할 수 없습니다.", HttpStatus.BAD_REQUEST)
        }
        if (slots.size != itemIds.size || slots.size != owned.size + previous.size) {
            throw ApiException("중복된 타입이 존재합니다.", HttpStatus.BAD_REQUEST)
        }
        if (owned.any { AvatarAssets.hidden(it.item.name) }) {
            throw ApiException("앱 업데이트가 필요한 아이템입니다.", HttpStatus.BAD_REQUEST)
        }
        checkVisibleSlots(avatarId, slots)
        if (replace) deleteAllByAvatarId(avatarId)
        if (owned.isNotEmpty()) avatarUserItemRepository.saveAll(owned.map { AvatarUserItem(avatarId, it) })
        return equipAlternatives(userId, avatarId, previous)
    }

    private fun visibleEquipment(avatarId: Long) =
        avatarUserItemQueryRepository.findAllByAvatarId(avatarId, includeInvalid = true)
            .filterNot { AvatarAssets.hidden(it.userItem.item.name) }

    private fun UserItem.expiryDelay(now: OffsetDateTime): Long? = when {
        isExpired -> 0L
        expireDateTime == null -> null
        !expireDateTime.isAfter(now) -> 0L
        else -> Duration.between(now, expireDateTime).toMillis().coerceAtLeast(1L)
    }

    fun nextExpiryInMs(avatarId: Long): Long? {
        val now = OffsetDateTime.now()
        return visibleEquipment(avatarId).mapNotNull { it.userItem.expiryDelay(now) }.minOrNull()
    }

    fun replaceExpired(userId: Long, avatarId: Long): List<ExpiredSlot> {
        val now = OffsetDateTime.now()
        val expired = visibleEquipment(avatarId).filter { it.userItem.expiryDelay(now) == 0L }
        if (expired.isEmpty()) return emptyList()
        avatarUserItemRepository.deleteAll(expired)
        return equipAlternatives(userId, avatarId, expired.map { it.userItem })
    }

    private fun equipAlternatives(userId: Long, avatarId: Long, previous: List<UserItem>): List<ExpiredSlot> {
        val now = OffsetDateTime.now()
        return previous.map { grant ->
            val type = grant.item.itemType.id
            // A disabled grant without expiry is removed by PUT, but does not trigger automatic equipment.
            val expired = grant.expiryDelay(now) == 0L
            val next = if (expired) {
                val request = ItemSearchRequest(itemTypeId = type, ownership = ItemOwnership.OWNED, size = 1)
                catalog.findItems(userId, request).firstOrNull()?.let { candidate ->
                    userItemService.getAllByItemIds(userId, listOf(candidate.id)).firstOrNull()
                }
            } else null
            if (next != null) avatarUserItemRepository.save(AvatarUserItem(avatarId, next))
            ExpiredSlot(
                expiredItemId = grant.item.id,
                itemTypeId = type,
                replacementItemId = next?.item?.id,
                expiredNames = if (expired) catalog.displayNames(grant.item.id) else emptyMap(),
                replacementNames = next?.let { catalog.displayNames(it.item.id) }.orEmpty()
            )
        }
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

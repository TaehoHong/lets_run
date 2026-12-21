package com.example.running.domain.avatar.service

import com.example.running.domain.activitylog.model.ActivityLogType
import com.example.running.domain.activitylog.aspect.RecordActivityLog
import com.example.running.domain.avatar.entity.Avatar
import com.example.running.domain.avatar.repository.AvatarRepository
import com.example.running.domain.avatar.service.dto.AvatarDto
import com.example.running.domain.user.entity.User
import com.example.running.exception.ApiException
import org.springframework.http.HttpStatus
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class AvatarService(
    private val avatarRepository: AvatarRepository,
    private val avatarUserItemService: AvatarUserItemService,
    private val itemService: ItemService
) {

    @Transactional
    fun createDefault(userId: Long) {
        saveAvatar(userId, true)
            .also {
                avatarUserItemService.createDefault(userId, it.id)
            }
    }

    @Transactional(readOnly = true)
    fun getMainAvatar(userId: Long): AvatarDto {
        val avatar = avatarRepository.findByUserIdAndIsMain(userId, true)
            ?: throw ApiException("Avatar not found", HttpStatus.NOT_FOUND)

        return AvatarDto(avatar, avatarUserItemService.getAllByAvatarId(avatar.id),
            nextExpiryInMs = avatarUserItemService.nextExpiryInMs(avatar.id))
    }

    @Transactional(rollbackFor = [Exception::class])
    fun replaceExpired(userId: Long, avatarId: Long): AvatarDto {
        val avatar = ownedAvatar(userId, avatarId)
        val changes = avatarUserItemService.replaceExpired(userId, avatarId)
        return AvatarDto(avatar, avatarUserItemService.getAllByAvatarId(avatarId), changes,
            nextExpiryInMs = avatarUserItemService.nextExpiryInMs(avatarId))
    }

    private fun saveAvatar(userId: Long, isMain: Boolean): Avatar {
        return avatarRepository.save(
            Avatar(
                user = User(userId),
                isMain = isMain,
                orderIndex = 0
            )
        )
    }

    @Transactional(readOnly = true)
    fun verifyAvatarExists(userId: Long, avatarId: Long) {
        if (!avatarRepository.existsByUserIdAndId(userId, avatarId)) {
            throw ApiException("Avatar not found", HttpStatus.NOT_FOUND)
        }
    }

    @Transactional(rollbackFor = [Exception::class])
    @RecordActivityLog(ActivityLogType.ITEM_EQUIP)
    fun put(userId: Long, avatarId: Long, itemIds: List<Long>, hairColor: String?): AvatarDto {
        val avatar = ownedAvatar(userId, avatarId)
        hairColor?.let { applyHairColor(avatar, it) }

        val expired = avatarUserItemService.saveAll(userId, avatarId, itemIds, replace = true)
        return AvatarDto(avatar, avatarUserItemService.getAllByAvatarId(avatarId), expired)
    }

    @Transactional(rollbackFor = [Exception::class])
    @RecordActivityLog(ActivityLogType.ITEM_EQUIP)
    fun addOrChangeItems(userId: Long, avatarId: Long, itemIds: List<Long>, hairColor: String? = null): AvatarDto {
        val avatar = ownedAvatar(userId, avatarId)
        hairColor?.let { applyHairColor(avatar, it) }

        itemService.getAllItemTypeId(itemIds)
            .let {
                avatarUserItemService.deleteAllByAvatarIdAndItemTypeIds(avatarId, it)
            }

        avatarUserItemService.saveAll(userId, avatarId, itemIds)

        return AvatarDto(avatar, avatarUserItemService.getAllByAvatarId(avatarId))
    }

    private fun ownedAvatar(userId: Long, avatarId: Long) =
        avatarRepository.findByUserIdAndId(userId, avatarId)
            ?: throw ApiException("Avatar not found", HttpStatus.NOT_FOUND)

    @Transactional
    fun updateHairColor(userId: Long, avatarId: Long, hairColor: String): AvatarDto {
        val avatar = ownedAvatar(userId, avatarId)
        applyHairColor(avatar, hairColor)
        return AvatarDto(avatar, avatarUserItemService.getAllByAvatarId(avatarId))
    }

    private fun applyHairColor(avatar: Avatar, hairColor: String) {
        // HEX 색상 형식 검증 (#FFFFFF 또는 #FFF)
        if (!hairColor.matches(Regex("^#([A-Fa-f0-9]{6}|[A-Fa-f0-9]{3})$"))) {
            throw ApiException("Invalid hair color format. Expected HEX format like #FFFFFF", HttpStatus.BAD_REQUEST)
        }

        avatar.hairColor = hairColor
    }
}

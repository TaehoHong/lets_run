package com.example.running.domain.avatar.service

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

    fun getMainAvatar(userId: Long): AvatarDto {
        val avatar = avatarRepository.findByUserIdAndIsMain(userId, true)
            ?: run { saveAvatar(userId, true) }

        return AvatarDto(
            avatar, avatarUserItemService.getAllByAvatarId(avatar.id))
    }

    fun saveAvatar(userId: Long, isMain: Boolean): Avatar {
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
    fun put(userId: Long, avatarId: Long, itemIds: List<Long>, hairColor: String?): AvatarDto {
        verifyAvatarExists(userId, avatarId)
        hairColor?.let { updateHairColor(avatarId, it) }

        avatarUserItemService.deleteAllByAvatarId(avatarId)

        avatarUserItemService.saveAll(userId, avatarId, itemIds)

        return getMainAvatar(userId)
    }

    @Transactional(rollbackFor = [Exception::class])
    fun addOrChangeItems(userId: Long, avatarId: Long, itemIds: List<Long>, hairColor: String? = null): AvatarDto {
        verifyAvatarExists(userId, avatarId)
        hairColor?.let { updateHairColor(avatarId, it) }

        itemService.getAllItemTypeId(itemIds)
            .let {
                avatarUserItemService.deleteAllByAvatarIdAndItemTypeIds(avatarId, it)
            }

        avatarUserItemService.saveAll(userId, avatarId, itemIds)

        return getMainAvatar(userId)
    }

    @Transactional(rollbackFor = [Exception::class])
    fun updateHairColor(avatarId: Long, hairColor: String) {
        // HEX 색상 형식 검증 (#FFFFFF 또는 #FFF)
        if (!hairColor.matches(Regex("^#([A-Fa-f0-9]{6}|[A-Fa-f0-9]{3})$"))) {
            throw ApiException("Invalid hair color format. Expected HEX format like #FFFFFF", HttpStatus.BAD_REQUEST)
        }

        avatarRepository.findById(avatarId)
            .orElseThrow { IllegalArgumentException("Avatar not found") }
            .apply { this.hairColor = hairColor }
    }
}
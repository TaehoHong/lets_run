package com.example.running.domain.avatar.service.dto

import com.example.running.domain.avatar.entity.Avatar
import com.example.running.domain.avatar.entity.AvatarUserItem

data class ExpiredSlot(
    val expiredItemId: Long,
    val itemTypeId: Short,
    val replacementItemId: Long?,
    val expiredNames: Map<String, String>,
    val replacementNames: Map<String, String>
)

class AvatarDto(
    val id: Long,
    val userId: Long,
    val isMain: Boolean,
    val hairColor: String,
    val avatarItemDtoList: List<AvatarItemDto>,
    val replacements: List<ExpiredSlot> = emptyList(),
    val nextExpiryInMs: Long? = null
) {
    constructor(
        avatar: Avatar, avatarUserItems: List<AvatarUserItem>,
        replacements: List<ExpiredSlot> = emptyList(), nextExpiryInMs: Long? = null
    ): this(
        id = avatar.id,
        userId = avatar.user.id,
        isMain = avatar.isMain,
        hairColor = avatar.hairColor,
        avatarItemDtoList = avatarUserItems.map { AvatarItemDto(it) },
        replacements = replacements,
        nextExpiryInMs = nextExpiryInMs
    )
}

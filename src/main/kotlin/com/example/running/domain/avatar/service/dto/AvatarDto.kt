package com.example.running.domain.avatar.service.dto

import com.example.running.domain.avatar.entity.Avatar
import com.example.running.domain.avatar.entity.AvatarUserItem

class AvatarDto(
    val id: Long,
    val userId: Long,
    val isMain: Boolean,
    val hairColor: String,
    val avatarItemDtoList: List<AvatarItemDto>,
    val expiredItemIds: List<Long> = emptyList()
) {
    constructor(avatar: Avatar, avatarUserItems: List<AvatarUserItem>, expiredItemIds: List<Long> = emptyList()): this(
        id = avatar.id,
        userId = avatar.user.id,
        isMain = avatar.isMain,
        hairColor = avatar.hairColor,
        avatarItemDtoList = avatarUserItems.map { AvatarItemDto(it) },
        expiredItemIds = expiredItemIds
    )
}
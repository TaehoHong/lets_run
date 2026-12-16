package com.example.running.domain.avatar.controller.dto

import com.example.running.domain.avatar.AvatarAssets
import com.example.running.domain.avatar.service.dto.AvatarDto

class AvatarResponse(
    val id: Long,
    val userId: Long,
    val isMain: Boolean,
    val hairColor: String,
    val avatarItems: List<AvatarItemResponse>,
    val expiredItemIds: List<Long> = emptyList()
) {

    constructor(avatarDto: AvatarDto) : this(
        id = avatarDto.id,
        userId = avatarDto.userId,
        isMain = avatarDto.isMain,
        hairColor = avatarDto.hairColor,
        avatarItems = avatarDto.avatarItemDtoList.filterNot { AvatarAssets.hidden(it.name) }.map { AvatarItemResponse(it) },
        expiredItemIds = avatarDto.expiredItemIds
    )
}
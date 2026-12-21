package com.example.running.domain.avatar.controller.dto

import com.example.running.domain.avatar.AvatarAssets
import com.example.running.domain.avatar.service.dto.AvatarDto
import com.example.running.domain.avatar.service.dto.ExpiredSlot

class AvatarResponse(
    val id: Long,
    val userId: Long,
    val isMain: Boolean,
    val hairColor: String,
    val avatarItems: List<AvatarItemResponse>,
    val expiredItemIds: List<Long> = emptyList(),
    val replacements: List<ExpiredSlot> = emptyList(),
    val nextExpiryInMs: Long? = null
) {

    constructor(avatarDto: AvatarDto) : this(
        id = avatarDto.id,
        userId = avatarDto.userId,
        isMain = avatarDto.isMain,
        hairColor = avatarDto.hairColor,
        avatarItems = avatarDto.avatarItemDtoList.filterNot { AvatarAssets.hidden(it.name) }.map { AvatarItemResponse(it) },
        expiredItemIds = avatarDto.replacements.map { it.expiredItemId },
        replacements = avatarDto.replacements,
        nextExpiryInMs = avatarDto.nextExpiryInMs
    )
}

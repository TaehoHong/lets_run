package com.example.running.domain.league.service.dto

data class LeagueParticipantDto(
    val id: Long,
    val userId: Long?,
    val nickname: String?,
    val profileImageUrl: String?,
    val totalDistance: Long,
    val rank: Int,
    val isBot: Boolean,
    val isMe: Boolean = false,
    val avatar: LeagueAvatarDto? = null
)

data class LeagueAvatarDto(
    val hairColor: String?,
    val equippedItems: List<LeagueEquippedItemDto>
)

data class LeagueEquippedItemDto(
    val id: Long,
    val name: String,
    val itemTypeId: Short,
    val unityFilePath: String
)

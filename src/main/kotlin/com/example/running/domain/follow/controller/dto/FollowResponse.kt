package com.example.running.domain.follow.controller.dto

import com.example.running.domain.league.service.dto.LeagueAvatarDto
import com.fasterxml.jackson.annotation.JsonFormat
import java.time.LocalDate

data class FriendProfileResponse(
    val code: String,
    val sharing: Boolean,
    val followingCount: Int,
    val followerCount: Int
) {
    override fun toString() = "FriendProfileResponse"
}

data class FriendResponse(val id: Long, val nickname: String, val avatar: LeagueAvatarDto?) {
    override fun toString() = "FriendResponse"
}

data class FriendLookupResponse(
    val id: Long,
    val nickname: String,
    val avatar: LeagueAvatarDto?,
    val following: Boolean
) {
    override fun toString() = "FriendLookupResponse"
}

data class InvitationLinkResponse(val token: String) {
    override fun toString() = "InvitationLinkResponse"
}

data class InvitationResponse(val id: Long, val inviter: FriendResponse)

data class FriendRankingResponse(
    @get:JsonFormat(shape = JsonFormat.Shape.STRING)
    val startDate: LocalDate,
    @get:JsonFormat(shape = JsonFormat.Shape.STRING)
    val endDate: LocalDate,
    val followingCount: Int,
    val entries: List<FriendRankingEntry>
) {
    override fun toString() = "FriendRankingResponse"
}

data class FriendRankingEntry(
    val id: Long,
    val nickname: String,
    val avatar: LeagueAvatarDto?,
    val distance: Long,
    val rank: Int,
    val me: Boolean
)

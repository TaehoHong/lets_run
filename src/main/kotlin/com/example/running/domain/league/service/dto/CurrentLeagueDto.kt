package com.example.running.domain.league.service.dto

import java.time.OffsetDateTime

data class CurrentLeagueDto(
    val tierName: String,
    val sessionId: Long,
    val myRank: Int,
    val totalParticipants: Int,
    val myDistance: Long,
    val promotionCutRank: Int,
    val relegationCutRank: Int,
    val remainingDays: Long,
    val seasonEndDatetime: OffsetDateTime,
    val participants: List<LeagueParticipantDto>
)

package com.example.running.domain.league.service

import com.example.running.domain.league.enums.LeagueTierType
import com.example.running.domain.league.repository.LeagueParticipantRepository
import com.example.running.domain.league.repository.LeagueRankEntry
import com.example.running.domain.league.repository.LeagueRankRepository
import com.example.running.domain.league.service.dto.CurrentLeagueDto
import org.springframework.context.ApplicationEventPublisher
import org.springframework.stereotype.Service
import java.util.UUID

enum class LeagueRankDropKind { PROMOTION_LOST, RELEGATION_RISK }

data class LeagueRankDropped(
    val eventId: UUID,
    val userId: Long,
    val participantId: Long,
    val kind: LeagueRankDropKind,
)

data class LeagueRankSnapshot(val sessionId: Long, val tier: LeagueTierType, val entries: List<LeagueRankEntry>) {
    fun participantFor(userId: Long): LeagueRankEntry? = entries.asSequence()
        .filter { it.userId == userId && !it.isBot }
        .maxByOrNull { it.participantId }
}

@Service
class LeagueRankChangeService(
    private val ranks: LeagueRankRepository,
    private val participants: LeagueParticipantRepository,
    private val events: ApplicationEventPublisher,
) {
    fun capture(sessionId: Long): LeagueRankSnapshot? {
        val tierId = ranks.lockActiveSession(sessionId) ?: return null
        return LeagueRankSnapshot(sessionId, LeagueTierType.fromId(tierId), ranks.currentRanks(sessionId))
    }

    fun publishDrops(before: LeagueRankSnapshot) {
        participants.flush()
        val after = ranks.currentRanks(before.sessionId)
        val previousRanks = before.entries.withIndex().associate { (index, entry) -> entry.participantId to index + 1 }
        val previousPromotion = CurrentLeagueDto.calculatePromotionCutRank(before.entries.size)
        val previousRelegation = CurrentLeagueDto.calculateRelegationCutRank(before.entries.size, before.tier)
        val promotion = CurrentLeagueDto.calculatePromotionCutRank(after.size)
        val relegation = CurrentLeagueDto.calculateRelegationCutRank(after.size, before.tier)

        after.forEachIndexed { index, entry ->
            if (entry.isBot) return@forEachIndexed
            val userId = entry.userId ?: return@forEachIndexed
            val previous = previousRanks[entry.participantId] ?: return@forEachIndexed
            val current = index + 1
            val kind = when {
                previous < previousRelegation && current >= relegation -> LeagueRankDropKind.RELEGATION_RISK
                previous <= previousPromotion && current > promotion -> LeagueRankDropKind.PROMOTION_LOST
                else -> return@forEachIndexed
            }
            events.publishEvent(LeagueRankDropped(UUID.randomUUID(), userId, entry.participantId, kind))
        }
    }
}

package com.example.running.domain.league.service

import com.example.running.domain.avatar.AvatarAssets
import com.example.running.domain.league.entity.LeagueParticipant
import com.example.running.domain.league.entity.LeagueSession
import com.example.running.domain.league.repository.LeagueAvatarRow
import com.example.running.domain.league.repository.LeagueParticipantRepository
import com.example.running.domain.league.service.dto.LeagueAvatarDto
import com.example.running.domain.league.service.dto.LeagueEquippedItemDto
import com.example.running.domain.league.service.dto.LeagueParticipantDto
import com.example.running.domain.user.entity.User
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional

@Service
class LeagueParticipantService(
    private val leagueParticipantRepository: LeagueParticipantRepository,
    private val rankChanges: LeagueRankChangeService,
    private val botAvatars: BotAvatarService,
) {

    @Transactional(isolation = Isolation.READ_COMMITTED, rollbackFor = [Exception::class])
    fun addParticipant(session: LeagueSession, user: User): LeagueParticipant {
        val before = rankChanges.capture(session.id) ?: error("League session is no longer active")
        val existing = before.participantFor(user.id)
        if (existing != null) return leagueParticipantRepository.findById(existing.participantId).orElseThrow()
        val participant = leagueParticipantRepository.save(LeagueParticipant.createParticipant(session, user))
        rankChanges.publishDrops(before)
        return participant
    }

    @Transactional(rollbackFor = [Exception::class])
    fun updateDistance(participantId: Long, distance: Long) {
        val participant = leagueParticipantRepository.findById(participantId)
            .orElseThrow { RuntimeException("참가자를 찾을 수 없습니다: $participantId") }
        participant.addDistance(distance)
    }

    @Transactional(isolation = Isolation.READ_COMMITTED, rollbackFor = [Exception::class])
    fun raiseDistance(session: LeagueSession, user: User, distance: Long): Boolean {
        val before = rankChanges.capture(session.id) ?: return false
        val entry = before.participantFor(user.id)
        if (distance <= (entry?.distance ?: 0L)) return false
        val participant = entry?.let { leagueParticipantRepository.findById(it.participantId).orElseThrow() }
            ?: leagueParticipantRepository.save(LeagueParticipant.createParticipant(session, user))
        participant.updateDistance(distance)
        rankChanges.publishDrops(before)
        return true
    }

    @Transactional(readOnly = true)
    fun getCurrentParticipant(userId: Long): LeagueParticipant? {
        return leagueParticipantRepository.findCurrentParticipantByUserId(userId)
    }

    @Transactional(readOnly = true)
    fun getRankedParticipants(sessionId: Long, currentUserId: Long? = null): List<LeagueParticipantDto> {
        // 참가자별 착장 행을 먼저 묶어 아이템 수와 관계없이 기존 순위를 유지한다.
        val rankingRows = leagueParticipantRepository.findRankingRows(sessionId)
        val botOutfits = botAvatars.resolve(rankingRows.mapNotNull { it.botAvatar }.toSet())
        return rankingRows
            .groupBy { it.id }.values.mapIndexed { index, rows ->
                val participant = rows.first()
                LeagueParticipantDto(
                    id = participant.id,
                    userId = participant.userId,
                    nickname = participant.nickname,
                    profileImageUrl = participant.profileImageUrl,
                    totalDistance = participant.totalDistance,
                    rank = index + 1,
                    isBot = participant.isBot,
                    isMe = currentUserId != null && participant.userId == currentUserId,
                    avatar = if (participant.isBot) participant.botAvatar?.let(botOutfits::get) else currentAvatar(rows)
                )
            }
    }

    @Transactional(readOnly = true)
    fun currentAvatars(userIds: Collection<Long>): Map<Long, LeagueAvatarDto?> {
        if (userIds.isEmpty()) return emptyMap()
        return leagueParticipantRepository.findCurrentAvatarRows(userIds)
            .groupBy { it.userId }
            .mapValues { (_, rows) -> currentAvatar(rows) }
    }

    private fun currentAvatar(rows: List<LeagueAvatarRow>): LeagueAvatarDto? {
        val participant = rows.first()
        val avatarId = participant.avatarId ?: return null
        val items = rows.mapNotNull { row ->
            if (row.avatarId != avatarId) return@mapNotNull null
            if (row.itemName?.let(AvatarAssets::hidden) == true) return@mapNotNull null
            LeagueEquippedItemDto(
                id = row.itemId ?: return@mapNotNull null,
                name = row.itemName ?: return@mapNotNull null,
                itemTypeId = row.itemTypeId ?: return@mapNotNull null,
                unityFilePath = row.unityFilePath ?: return@mapNotNull null
            )
        }
        return LeagueAvatarDto(participant.hairColor, items)
    }

    @Transactional(readOnly = true)
    fun countParticipants(sessionId: Long): Int {
        return leagueParticipantRepository.countBySessionId(sessionId)
    }

}

package com.example.running.domain.league.service

import com.example.running.domain.league.entity.LeagueParticipant
import com.example.running.domain.league.entity.LeagueSession
import com.example.running.domain.league.repository.LeagueParticipantRepository
import com.example.running.domain.league.service.dto.LeagueParticipantDto
import com.example.running.domain.user.entity.User
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional

@Service
class LeagueParticipantService(
    private val leagueParticipantRepository: LeagueParticipantRepository,
    private val rankChanges: LeagueRankChangeService,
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
        val participants = leagueParticipantRepository
            .findByLeagueSessionIdOrderByTotalDistanceDescDistanceAchievedAtAscIdAsc(sessionId)

        return participants.mapIndexed { index, participant ->
            LeagueParticipantDto.from(participant, index + 1, currentUserId)
        }
    }

    @Transactional(readOnly = true)
    fun countParticipants(sessionId: Long): Int {
        return leagueParticipantRepository.countBySessionId(sessionId)
    }

}

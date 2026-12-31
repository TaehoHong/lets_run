package com.example.running.domain.league.service

import com.example.running.domain.common.dto.CursorResult
import com.example.running.domain.league.entity.LeagueParticipant
import com.example.running.domain.league.entity.LeagueSession
import com.example.running.domain.league.enums.LeagueTierType
import com.example.running.domain.league.enums.PromotionStatus
import com.example.running.domain.league.repository.LeagueParticipantRepository
import com.example.running.domain.league.service.dto.CurrentLeagueDto
import com.example.running.domain.league.service.dto.LeagueHistoryDto
import com.example.running.domain.league.service.dto.LeagueProfileDto
import com.example.running.domain.league.service.dto.LeagueResultDto
import com.example.running.domain.running.repository.RunningRecordRepository
import com.example.running.domain.user.repository.UserRepository
import com.example.running.exception.ApiException
import org.springframework.http.HttpStatus
import io.github.oshai.kotlinlogging.KotlinLogging
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional

private val logger = KotlinLogging.logger {}

@Service
class LeagueService(
    private val leagueSessionService: LeagueSessionService,
    private val leagueParticipantService: LeagueParticipantService,
    private val userLeagueInfoService: UserLeagueInfoService,
    private val leagueParticipantRepository: LeagueParticipantRepository,
    private val userRepository: UserRepository,
    private val runningRecordRepository: RunningRecordRepository
) {

    /**
     * 현재 리그 정보 조회
     */
    @Transactional(readOnly = true)
    fun getCurrentLeague(userId: Long): CurrentLeagueDto? {
        val participant = leagueParticipantService.getCurrentParticipant(userId)
            ?: return null

        val session = participant.leagueSession
        val tierType = LeagueTierType.fromId(session.tier.id)

        val rankedParticipants = leagueParticipantService.getRankedParticipants(session.id, userId)
        val totalParticipants = rankedParticipants.size
        val myRank = rankedParticipants.find { it.isMe }?.rank ?: 0

        return CurrentLeagueDto(
            tierName = session.tier.name,
            sessionId = session.id,
            myRank = myRank,
            totalParticipants = totalParticipants,
            myDistance = participant.totalDistance,
            promotionCutRank = LeagueRankPolicy.lastPromotionRank(totalParticipants),
            relegationCutRank = LeagueRankPolicy.firstRelegationRank(totalParticipants, tierType),
            remainingDays = leagueSessionService.calculateRemainingDays(session.endDatetime),
            seasonEndDatetime = session.endDatetime,
            participants = rankedParticipants
        )
    }

    /**
     * 리그 프로필 조회
     */
    @Transactional(readOnly = true)
    fun getLeagueProfile(userId: Long): LeagueProfileDto? {
        return userLeagueInfoService.getLeagueProfile(userId)
    }

    /**
     * 유저를 리그에 참가시킴 (신규 유저 또는 시즌 시작 시)
     * 사용자의 현재 티어에 맞는 세션에 참여시킴
     */
    @Transactional(isolation = Isolation.READ_COMMITTED, rollbackFor = [Exception::class])
    fun joinLeague(userId: Long): LeagueParticipant {
        leagueParticipantService.getCurrentParticipant(userId)?.let { return it }
        val user = userRepository.findById(userId)
            .orElseThrow { RuntimeException("유저를 찾을 수 없습니다: $userId") }
        return leagueParticipantService.addParticipant(sessionForNewParticipant(userId), user)
    }

    @Transactional(isolation = Isolation.READ_COMMITTED, rollbackFor = [Exception::class])
    fun raiseCurrentLeagueDistance(userId: Long): Boolean {
        val user = userRepository.findById(userId)
            .orElseThrow { RuntimeException("유저를 찾을 수 없습니다: $userId") }
        val session = leagueParticipantService.getCurrentParticipant(userId)?.leagueSession
            ?: sessionForNewParticipant(userId)

        val totalDistance = runningRecordRepository.sumIncludedDistanceByUserIdAndEndDatetimeBetween(
            userId = userId,
            start = session.startDatetime,
            end = session.endDatetime
        )
        if (totalDistance <= 0) return false

        return leagueParticipantService.raiseDistance(session, user, totalDistance)
    }

    private fun sessionForNewParticipant(userId: Long): LeagueSession {
        val tier = userLeagueInfoService.getTierForAssignment(userId)
        if (tier != null) {
            // 정산의 티어 변경을 기다리는 동안 다른 요청이 먼저 참가했을 수 있다.
            return leagueParticipantService.getCurrentParticipant(userId)?.leagueSession
                ?: leagueSessionService.getOrCreateActiveSeasonByTier(tier)
        }
        // Resolve the session before a new league profile takes a shared FK lock on the tier.
        val session = leagueSessionService.getOrCreateActiveSeasonByTier(LeagueTierType.BRONZE)
        userLeagueInfoService.ensureProfile(userId)
        return session
    }

    /**
     * 미확인 리그 결과 조회
     */
    @Transactional(readOnly = true)
    fun getUncheckedResult(userId: Long): LeagueResultDto? {
        val participant = leagueParticipantRepository.findUncheckedResultByUserId(userId)
            ?: return null

        return resultFor(participant, userId)
    }

    @Transactional(readOnly = true)
    fun getResult(userId: Long, participantId: Long): LeagueResultDto {
        val participant = ownedResult(userId, participantId)
        return resultFor(participant, userId)
            ?: throw ApiException("Result not found", HttpStatus.NOT_FOUND)
    }

    @Transactional
    fun confirmResultById(userId: Long, participantId: Long) {
        ownedResult(userId, participantId).markResultChecked()
    }

    private fun ownedResult(userId: Long, participantId: Long): LeagueParticipant {
        val participant = leagueParticipantRepository.findById(participantId).orElse(null)
        if (participant?.user?.id != userId || participant.promotionStatus == null) {
            throw ApiException("Result not found", HttpStatus.NOT_FOUND)
        }
        return participant
    }

    private fun resultFor(participant: LeagueParticipant, userId: Long): LeagueResultDto? {

        val session = participant.leagueSession
        val sessionTier = LeagueTierType.fromId(session.tier.id)  // 정산 전 세션 티어
        val resultStatus = participant.promotionStatus ?: return null

        // currentTier: 결과 적용 후의 티어로 계산
        val currentTier = when (resultStatus) {
            PromotionStatus.PROMOTED -> LeagueTierType.getNextTier(sessionTier) ?: sessionTier
            PromotionStatus.RELEGATED -> LeagueTierType.getPreviousTier(sessionTier) ?: sessionTier
            PromotionStatus.REBIRTH -> LeagueTierType.GOLD  // 환생 시 골드에서 다시 시작
            PromotionStatus.MAINTAINED -> sessionTier
        }

        // previousTier: 정산 전 티어 (세션 티어)
        val previousTier = sessionTier

        // 그룹 내 전체 참가자 수
        val totalParticipants = leagueParticipantService.countParticipants(session.id)

        // 보상 포인트 계산 (승격/환생 시에만) - currentTier 기준으로 보상 지급
        val rewardPoints = LeagueResultDto.calculateRewardPoints(resultStatus, currentTier)

        // 순위표용 참가자 조회
        val rankedParticipants = leagueParticipantService.getRankedParticipants(session.id, userId)

        return LeagueResultDto(
            previousTier = previousTier,
            currentTier = currentTier,
            resultStatus = resultStatus,
            finalRank = participant.finalRank ?: 0,
            totalParticipants = totalParticipants,
            totalDistance = participant.totalDistance,
            rewardPoints = rewardPoints,
            participants = rankedParticipants
        )
    }

    /**
     * 리그 결과 확인 처리
     */
    @Transactional(rollbackFor = [Exception::class])
    fun confirmResult(userId: Long) {
        val participant = leagueParticipantRepository.findUncheckedResultByUserId(userId)
            ?: return

        participant.markResultChecked()
        leagueParticipantRepository.save(participant)
    }

    /**
     * 리그 히스토리 조회 (종료된 시즌)
     */
    @Transactional(readOnly = true)
    fun getHistory(userId: Long, cursor: Long?, size: Int): CursorResult<LeagueHistoryDto> {
        if (size < 1) throw ApiException("Invalid page size", HttpStatus.BAD_REQUEST)
        val participants = leagueParticipantRepository.findHistoryByUserId(userId, cursor, size)
        val page = participants.take(size)
        val counts = leagueParticipantRepository.countBySessionIds(page.map { it.leagueSession.id })
        val histories = page.map { participant ->
            LeagueHistoryDto.from(participant, counts.getValue(participant.leagueSession.id))
        }
        return CursorResult(histories, histories.lastOrNull()?.id, participants.size > size)
    }
}

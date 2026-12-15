package com.example.running.domain.league.service

import com.example.running.domain.league.entity.LeagueParticipant
import com.example.running.domain.league.enums.LeagueTierType
import com.example.running.domain.league.enums.PromotionStatus
import com.example.running.domain.league.repository.LeagueParticipantRepository
import com.example.running.domain.league.enums.LeagueSessionState
import com.example.running.domain.notification.service.NotificationService
import io.github.oshai.kotlinlogging.KotlinLogging
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.OffsetDateTime

private val logger = KotlinLogging.logger {}

/**
 * 리그 정산 서비스
 */
@Service
class LeagueSettlementService(
    private val leagueSessionService: LeagueSessionService,
    private val leagueParticipantRepository: LeagueParticipantRepository,
    private val userLeagueInfoService: UserLeagueInfoService,
    private val notificationService: NotificationService,
) {
    /**
     * 그룹별 정산 처리
     */
    private fun processGroupSettlement(tierType: LeagueTierType, participants: List<LeagueParticipant>) {

        val totalCount = participants.size
        val promotionCut = LeagueRankPolicy.lastPromotionRank(totalCount)
        val relegationCut = LeagueRankPolicy.firstRelegationRank(totalCount, tierType)

        participants.forEachIndexed { index, participant ->
            val rank = index + 1
            val status = determinePromotionStatus(rank, promotionCut, relegationCut, tierType)

            participant.setResult(rank, status)

            // Protected 플래그 설정 (승격/유지/환생인 경우)
            if (status != PromotionStatus.RELEGATED) {
                participant.markProtected()
            }
        }
    }

    /**
     * 즉시 정산 실행 (단순화된 흐름)
     * - 순위 산정 + 승격/강등 결정
     * - 유저에게 즉시 반영
     * - ACTIVE → FINALIZED 직접 전환
     */
    @Transactional(rollbackFor = [Exception::class])
    fun executeImmediateSettlement(sessionId: Long, cutoff: OffsetDateTime) {
        logger.info { "즉시 정산 시작: 세션 $sessionId" }

        val session = leagueSessionService.getForSettlement(sessionId)
        if (session.state != LeagueSessionState.ACTIVE || session.endDatetime.isAfter(cutoff)) return
        val participants = leagueParticipantRepository.findAllBySessionIdWithUser(sessionId)
            .sortedWith(compareByDescending<LeagueParticipant> { it.totalDistance }
                .thenBy { it.distanceAchievedAt?.toInstant() }
                .thenBy { it.id })

        // 1. 정산 처리 (순위, 승격/강등 결정)
        processGroupSettlement(LeagueTierType.fromId(session.tier.id), participants)

        // 2. 유저에게 즉시 반영
        participants.forEach { participant ->
            participant.user?.let { user ->
                participant.promotionStatus?.let { status ->
                    userLeagueInfoService.applyPromotionStatus(user.id, status)
                    logger.debug { "유저 ${user.id}: $status 적용" }
                }
            }
        }

        // 3. 상태 전환: ACTIVE → FINALIZED
        session.finalize()

        participants.filter { !it.isBot }.forEach { participant ->
            participant.user?.let { notificationService.leagueResult(it.id, participant.id, participant.finalRank!!) }
        }

        logger.info { "즉시 정산 완료: 세션 $sessionId, ${participants.size}명 처리" }
    }

    /**
     * 승격/강등 상태 결정
     */
    private fun determinePromotionStatus(
        rank: Int,
        promotionCut: Int,
        relegationCut: Int,
        tierType: LeagueTierType
    ): PromotionStatus {
        return when {
            rank <= promotionCut -> {
                if (LeagueTierType.isHighestTier(tierType)) {
                    PromotionStatus.REBIRTH
                } else {
                    PromotionStatus.PROMOTED
                }
            }
            rank >= relegationCut -> {
                PromotionStatus.RELEGATED
            }
            else -> PromotionStatus.MAINTAINED
        }
    }
}

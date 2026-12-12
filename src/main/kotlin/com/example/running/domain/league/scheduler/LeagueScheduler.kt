package com.example.running.domain.league.scheduler

import com.example.running.domain.league.enums.LeagueSessionState
import com.example.running.domain.league.service.LeagueSessionService
import com.example.running.domain.league.service.LeagueSettlementService
import io.github.oshai.kotlinlogging.KotlinLogging
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component

private val logger = KotlinLogging.logger {}

@Component
class LeagueScheduler(
    private val leagueSessionService: LeagueSessionService,
    private val leagueSettlementService: LeagueSettlementService,
) {

    /**
     * 일요일 23:59:59 - 시즌 종료 + 즉시 정산 + 확정
     * ACTIVE → FINALIZED 직접 전환
     */
    @Scheduled(cron = "59 59 23 * * SUN", zone = "Asia/Seoul")
    fun endSeason() {
        logger.info { "시즌 종료 스케줄러 실행" }

        var cursor: Long? = null
        val failed = mutableListOf<Long>()
        do {
            val page = leagueSessionService.getAllLeagueSeasonId(LeagueSessionState.ACTIVE, cursor, 10)
            cursor = page.cursor
            page.content.forEach { id ->
                if (!settle(id)) failed.add(id)
            }
        } while (page.hasNext)

        // A failed transaction has rolled back. Give only those sessions one more attempt.
        failed.forEach { settle(it) }
    }

    private fun settle(sessionId: Long): Boolean = try {
        leagueSettlementService.executeImmediateSettlement(sessionId)
        true
    } catch (error: Exception) {
        logger.error(error) { "리그 정산 실패: 세션 $sessionId" }
        false
    }
}

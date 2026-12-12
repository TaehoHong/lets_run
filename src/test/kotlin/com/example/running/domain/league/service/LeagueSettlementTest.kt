package com.example.running.domain.league.service

import com.example.running.domain.common.dto.CursorResult
import com.example.running.domain.league.entity.LeagueParticipant
import com.example.running.domain.league.entity.LeagueSession
import com.example.running.domain.league.entity.LeagueTier
import com.example.running.domain.league.enums.LeagueSessionState
import com.example.running.domain.league.enums.LeagueTierType
import com.example.running.domain.league.enums.PromotionStatus
import com.example.running.domain.league.repository.LeagueParticipantRepository
import com.example.running.domain.league.scheduler.LeagueScheduler
import com.example.running.domain.notification.service.NotificationService
import com.example.running.domain.user.entity.User
import org.junit.jupiter.api.Test
import org.mockito.Mockito.*
import java.time.OffsetDateTime
import kotlin.test.assertEquals

class LeagueSettlementTest {
    private val sessions = mock(LeagueSessionService::class.java)
    private val participants = mock(LeagueParticipantRepository::class.java)
    private val notifications = mock(NotificationService::class.java)
    private val tiers = mock(UserLeagueInfoService::class.java)
    private val settlement = LeagueSettlementService(sessions, participants, tiers, notifications)

    @Test
    fun `tied runners use achievement time then id and repeated settlement does not repeat promotions`() {
        val start = OffsetDateTime.parse("2026-10-01T00:00:00Z")
        val session = LeagueSession(1, LeagueTier(LeagueTierType.SILVER), start, start.plusDays(7))
        fun runner(id: Long, seconds: Long) = LeagueParticipant(id, session, User(id), 1000, start.plusSeconds(seconds))
        val runners = listOf(runner(1, 50), runner(2, 20), runner(5, 10), runner(4, 10), runner(3, 10))
        `when`(sessions.getForSettlement(1)).thenReturn(session)
        `when`(participants.findAllBySessionIdWithUser(1)).thenReturn(runners)

        settlement.executeImmediateSettlement(1)
        settlement.executeImmediateSettlement(1)

        assertEquals(listOf(5, 4, 3, 2, 1), runners.map { it.finalRank })
        assertEquals(PromotionStatus.RELEGATED, runners.first().promotionStatus)
        assertEquals(PromotionStatus.MAINTAINED, runners[2].promotionStatus)
        assertEquals(PromotionStatus.PROMOTED, runners[3].promotionStatus)
        verify(tiers).applyPromotionStatus(4, PromotionStatus.PROMOTED)
        verify(notifications).leagueResult(4, 4, 2)
    }

    @Test
    fun `a failed settlement does not skip the next season and retries only the failure`() {
        val service = mock(LeagueSettlementService::class.java)
        `when`(sessions.getAllLeagueSeasonId(LeagueSessionState.ACTIVE, null, 10))
            .thenReturn(CursorResult(listOf(1L, 2L, 3L), 3L, false))
        doThrow(IllegalStateException("temporary failure")).doNothing().`when`(service).executeImmediateSettlement(2)
        LeagueScheduler(sessions, service).endSeason()
        verify(service).executeImmediateSettlement(1)
        verify(service).executeImmediateSettlement(3)
        verify(service, times(2)).executeImmediateSettlement(2)
    }
}

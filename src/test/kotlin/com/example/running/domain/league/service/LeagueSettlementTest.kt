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
import java.time.ZoneOffset
import kotlin.test.assertEquals

class LeagueSettlementTest {
    private val sessions = mock(LeagueSessionService::class.java)
    private val participants = mock(LeagueParticipantRepository::class.java)
    private val notifications = mock(NotificationService::class.java)
    private val tiers = mock(UserLeagueInfoService::class.java)
    private val settlement = LeagueSettlementService(sessions, participants, tiers, notifications)

    @Test
    fun `a new week returned during delayed settlement stays open after locking`() {
        val monday = OffsetDateTime.parse("2026-12-14T00:00:00+09:00")
        val next = LeagueSession(2, LeagueTier(LeagueTierType.BRONZE), monday, monday.plusWeeks(1).minusSeconds(1))
        val runner = LeagueParticipant(11, next, User(7), 1000)
        `when`(sessions.getForSettlement(2)).thenReturn(next)
        `when`(participants.findAllBySessionIdWithUser(2)).thenReturn(listOf(runner))

        settlement.executeImmediateSettlement(2, monday.plusSeconds(1))

        assertEquals(LeagueSessionState.ACTIVE, next.state)
        assertEquals(null, runner.promotionStatus)
    }

    @Test
    fun `tied runners use achievement time then id and repeated settlement does not repeat promotions`() {
        val start = OffsetDateTime.parse("2026-10-01T00:00:00Z")
        val session = LeagueSession(1, LeagueTier(LeagueTierType.SILVER), start, start.plusDays(7))
        fun runner(id: Long, seconds: Long) = LeagueParticipant(id, session, User(id), 1000, start.plusSeconds(seconds))
        val runners = listOf(runner(1, 50), runner(2, 20), runner(5, 10), runner(4, 10), runner(3, 10))
        `when`(sessions.getForSettlement(1)).thenReturn(session)
        `when`(participants.findAllBySessionIdWithUser(1)).thenReturn(runners)

        settlement.executeImmediateSettlement(1, session.endDatetime)
        settlement.executeImmediateSettlement(1, session.endDatetime)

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
        val cutoff = OffsetDateTime.parse("2026-12-13T14:59:59Z")
        `when`(sessions.getAllLeagueSeasonId(LeagueSessionState.ACTIVE, null, 10, cutoff))
            .thenReturn(CursorResult((1L..10L).toList(), 10L, true))
        `when`(sessions.getAllLeagueSeasonId(LeagueSessionState.ACTIVE, 10L, 10, cutoff))
            .thenReturn(CursorResult(listOf(11L), 11L, false))
        doThrow(IllegalStateException("temporary failure")).doNothing().`when`(service).executeImmediateSettlement(2, cutoff)
        mockStatic(OffsetDateTime::class.java, CALLS_REAL_METHODS).use { clock ->
            clock.`when`<OffsetDateTime> { OffsetDateTime.now(ZoneOffset.UTC) }.thenReturn(cutoff, cutoff.plusSeconds(2))
            LeagueScheduler(sessions, service).endSeason()
        }
        verify(service).executeImmediateSettlement(1, cutoff)
        verify(service).executeImmediateSettlement(11, cutoff)
        verify(service, times(2)).executeImmediateSettlement(2, cutoff)
    }
}

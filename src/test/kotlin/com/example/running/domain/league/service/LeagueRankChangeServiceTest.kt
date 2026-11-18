package com.example.running.domain.league.service

import com.example.running.domain.league.enums.LeagueTierType
import com.example.running.domain.league.repository.LeagueParticipantRepository
import com.example.running.domain.league.repository.LeagueRankEntry
import com.example.running.domain.league.repository.LeagueRankRepository
import org.junit.jupiter.api.Test
import org.mockito.Mockito.mock
import org.mockito.Mockito.`when`
import org.springframework.context.ApplicationEventPublisher
import kotlin.test.assertEquals

class LeagueRankChangeServiceTest {
    private val repository = mock(LeagueRankRepository::class.java)
    private val events = mutableListOf<LeagueRankDropped>()
    private val service = LeagueRankChangeService(repository, mock(LeagueParticipantRepository::class.java),
        ApplicationEventPublisher { event -> events += event as LeagueRankDropped })
    private val entries = (1L..20L).map { LeagueRankEntry(it, it, 1000L - it, false) }

    @Test
    fun `a move from eighteenth to fifth displaces only the two old cutoff users`() {
        `when`(repository.currentRanks(1)).thenReturn(entries.toMutableList().apply { add(4, removeAt(17)) })

        service.publishDrops(LeagueRankSnapshot(1, LeagueTierType.SILVER, entries))

        assertEquals(listOf(6L to LeagueRankDropKind.PROMOTION_LOST, 16L to LeagueRankDropKind.RELEGATION_RISK),
            events.map { it.userId to it.kind })
    }

    @Test
    fun `a new bot in bronze changes the promotion cutoff without creating relegation alerts`() {
        `when`(repository.currentRanks(1)).thenReturn(listOf(LeagueRankEntry(21, null, 5000, true)) + entries)

        service.publishDrops(LeagueRankSnapshot(1, LeagueTierType.BRONZE, entries))

        assertEquals(emptyList(), events)
    }
}

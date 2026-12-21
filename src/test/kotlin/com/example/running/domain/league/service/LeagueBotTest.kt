package com.example.running.domain.league.service

import com.example.running.domain.avatar.entity.Item
import com.example.running.domain.avatar.entity.ItemType
import com.example.running.domain.avatar.repository.ItemRepository
import com.example.running.domain.common.dto.CursorResult
import com.example.running.domain.league.entity.LeagueParticipant
import com.example.running.domain.league.entity.LeagueSession
import com.example.running.domain.league.entity.LeagueTier
import com.example.running.domain.league.enums.BotType
import com.example.running.domain.league.enums.LeagueSessionState
import com.example.running.domain.league.enums.LeagueTierType
import com.example.running.domain.league.repository.LeagueParticipantRepository
import com.example.running.domain.league.repository.LeagueRankEntry
import com.example.running.domain.league.scheduler.LeagueBotScheduler
import org.junit.jupiter.api.Test
import org.mockito.Mockito.*
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneOffset
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class LeagueBotTest {
    private val sessions = mock(LeagueSessionService::class.java)
    private val participants = mock(LeagueParticipantRepository::class.java)
    private val changes = mock(LeagueRankChangeService::class.java)
    private val items = mock(ItemRepository::class.java)
    private val service = BotManagementService(sessions, participants, BotAvatarService(items), changes)
    private val monday = OffsetDateTime.parse("2026-12-06T15:00:00Z")
    private val session = LeagueSession(2, LeagueTier(LeagueTierType.BRONZE), monday, monday.plusWeeks(1).minusSeconds(1))
    private val runner = LeagueRankEntry(1, 7, 1000, false)

    @Test
    fun `one failing session does not prevent the second session's Sunday update`() {
        val sunday = monday.plusDays(6)
        val bot = LeagueParticipant.createBot(session, 0, BotType.PACER, "runner", 0)
        `when`(sessions.getAllLeagueSeasonId(LeagueSessionState.ACTIVE, null, 10))
            .thenReturn(CursorResult(listOf(1L, 2L), 2L, false))
        `when`(changes.capture(1)).thenThrow(IllegalStateException("unavailable"))
        `when`(changes.capture(2)).thenReturn(LeagueRankSnapshot(2, LeagueTierType.BRONZE, listOf(runner)))
        `when`(sessions.getById(2)).thenReturn(session)
        val targetDate = LocalDate.of(2026, 12, 13)
        `when`(participants.findBotsToUpdateBySlot(2, 0, targetDate)).thenReturn(listOf(bot))

        mockStatic(OffsetDateTime::class.java, CALLS_REAL_METHODS).use { clock ->
            clock.`when`<OffsetDateTime> { OffsetDateTime.now(ZoneOffset.UTC) }.thenReturn(sunday)
            LeagueBotScheduler(sessions, service).updateBotDistance()
        }

        assertEquals(targetDate, bot.lastBotUpdateDate)
        assertTrue(bot.totalDistance in 6669L..7371L)
    }

    @Test
    fun `a late Sunday first fill uses full distance for pacers`() {
        val bots = injectAt(listOf(session.createdDatetime.plusDays(6)))
        assertEquals(19, bots.size)
        assertTrue(bots.all { it.botName?.matches(Regex("태호군-[a-z0-9]{6}")) == true })
        assertEquals(6, bots.count { it.botType == BotType.PACER })
        assertTrue(bots.filter { it.botType == BotType.PACER }.all { it.totalDistance in 6669L..7371L })
    }

    @Test
    fun `both bot types save an outfit from the active catalog when they join`() {
        `when`(items.findActiveEquipment()).thenReturn(listOf(
            Item(11, ItemType(1, "HAIR"), "Normal_Hair9", "Hair/", "Hair/", 0),
            Item(22, ItemType(2, "CLOTH"), "New_Cloth_10", "Cloth/", "Cloth/", 0),
            Item(33, ItemType(3, "PANT"), "New_Pant_02", "Pant/", "Pant/", 0),
            Item(44, ItemType(4, "SHOE"), "New_Shoe_02", "Shoe/", "Shoe/", 0),
        ))
        val bots = injectAt(listOf(session.createdDatetime.plusDays(6)))
        assertEquals(setOf(BotType.PACER, BotType.COMPETITOR), bots.map { it.botType }.toSet())
        assertEquals(setOf(listOf(11L, 22L, 33L, 44L)), bots.map { assertNotNull(it.botAvatar).itemIds() }.toSet())
    }

    @Test
    fun `half hourly fills reach the same six pacers as a single batch`() {
        val bots = injectAt((6L..48L).map { session.createdDatetime.plusMinutes(it * 30) })
        assertEquals(6, bots.count { it.botType == BotType.PACER })
        assertEquals(13, bots.count { it.botType == BotType.COMPETITOR })
    }

    private fun injectAt(times: List<OffsetDateTime>): List<LeagueParticipant> {
        val saved = mutableListOf<LeagueParticipant>()
        `when`(sessions.getById(2)).thenReturn(session)
        `when`(changes.capture(2)).thenAnswer {
            val existing = saved.mapIndexed { index, bot ->
                LeagueRankEntry(index + 2L, null, bot.totalDistance, true, bot.botType)
            }
            LeagueRankSnapshot(2, LeagueTierType.BRONZE, existing + runner)
        }
        `when`(participants.save(any(LeagueParticipant::class.java))).thenAnswer { call ->
            call.getArgument<LeagueParticipant>(0).also { saved.add(it) }
        }
        mockStatic(OffsetDateTime::class.java, CALLS_REAL_METHODS).use { clock ->
            times.forEach { now ->
                clock.`when`<OffsetDateTime> { OffsetDateTime.now(ZoneOffset.UTC) }.thenReturn(now)
                service.executeProgressiveBotInjection(2)
            }
        }
        return saved
    }
}

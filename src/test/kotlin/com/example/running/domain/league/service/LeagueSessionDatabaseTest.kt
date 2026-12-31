package com.example.running.domain.league.service

import com.example.running.domain.avatar.service.AvatarEquipmentDatabaseTest
import com.example.running.domain.avatar.service.AvatarService
import com.example.running.domain.league.repository.LeagueParticipantRepository
import com.example.running.domain.league.controller.LeagueController
import com.example.running.domain.league.entity.BotAvatar
import com.example.running.domain.league.entity.LeagueParticipant
import com.example.running.domain.league.entity.LeagueSession
import com.example.running.domain.league.entity.LeagueTier
import com.example.running.domain.league.enums.LeagueTierType
import com.example.running.domain.league.enums.BotType
import com.example.running.domain.league.enums.PromotionStatus
import com.example.running.domain.league.repository.LeagueRankRepository
import com.example.running.domain.league.repository.LeagueSessionRepository
import com.example.running.domain.running.entity.RunningRecord
import com.example.running.domain.running.enums.RunningAcceptanceStatus
import com.example.running.domain.running.repository.RunningRecordRepository
import com.example.running.domain.user.entity.User
import com.example.running.domain.user.repository.UserRepository
import com.example.running.security.vo.AuthenticationVo
import jakarta.persistence.EntityManager
import jakarta.persistence.PersistenceContext
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.context.annotation.Configuration
import org.springframework.context.annotation.Import
import org.springframework.data.jpa.repository.config.EnableJpaRepositories
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.security.authentication.TestingAuthenticationToken
import org.springframework.security.core.context.SecurityContextHolder
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig
import org.springframework.transaction.annotation.Transactional
import org.springframework.transaction.support.TransactionTemplate
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.concurrent.CyclicBarrier
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull

@EnabledIfEnvironmentVariable(named = "AVATAR_EQUIPMENT_TEST_DB_URL", matches = "jdbc:mariadb://127[.]0[.]0[.]1:[0-9]+/test_avatar")
@SpringJUnitConfig(LeagueSessionDatabaseTest.Config::class)
class LeagueSessionDatabaseTest @Autowired constructor(
    private val league: LeagueService,
    private val avatars: AvatarService,
    private val participants: LeagueParticipantRepository,
    private val jdbc: JdbcTemplate,
    private val tx: TransactionTemplate,
) {
    @Configuration
    @EnableJpaRepositories(basePackageClasses = [LeagueSessionRepository::class, UserRepository::class,
        RunningRecordRepository::class])
    @Import(AvatarEquipmentDatabaseTest.Config::class, LeagueService::class, LeagueSessionService::class,
        UserLeagueInfoService::class, LeagueParticipantService::class, LeagueRankChangeService::class,
        LeagueRankRepository::class, BotAvatarService::class)
    class Config

    @PersistenceContext private lateinit var em: EntityManager

    @Test
    @Transactional
    fun `a stored bot outfit is returned in both active and finalized rankings`() {
        val runner = User(0).also(em::persist)
        val now = OffsetDateTime.now(ZoneOffset.UTC)
        val session = LeagueSession(tier = em.getReference(LeagueTier::class.java, LeagueTierType.BRONZE.id),
            startDatetime = now.minusHours(1), endDatetime = now.plusHours(1)).also(em::persist)
        val participant = LeagueParticipant(leagueSession = session, user = runner).also(em::persist)
        val outfit = BotAvatar(itemId("New_Hair_06"), itemId("New_Cloth_10"), itemId("New_Pant_02"), null, "#4169E1")
        val bot = LeagueParticipant.createBot(session, 1200, BotType.PACER, "태호군-a7k2m9", botAvatar = outfit)
            .also(em::persist)
        em.flush()
        em.clear()

        assertEquals(outfit, participants.findById(bot.id).orElseThrow().botAvatar)
        val current = assertNotNull(league.getCurrentLeague(runner.id)).participants.single { it.isBot }
        assertEquals("태호군-a7k2m9", current.nickname)
        val appearance = assertNotNull(current.avatar)
        assertEquals("#4169E1", appearance.hairColor)
        assertEquals(listOf("New_Hair_06", "New_Cloth_10", "New_Pant_02"), appearance.equippedItems.map { it.name })

        em.find(LeagueSession::class.java, session.id).finalize()
        em.find(LeagueParticipant::class.java, participant.id).setResult(2, PromotionStatus.MAINTAINED)
        em.flush()
        val result = league.getResult(runner.id, participant.id).participants.single { it.isBot }
        assertEquals(appearance, result.avatar)
    }

    private fun itemId(name: String): Long =
        jdbc.queryForObject("SELECT id FROM item WHERE name = ?", Long::class.java, name)!!

    @Test
    @Transactional
    fun `expired equipment does not remove a runner from the ranking`() {
        val runner = User(0)
        em.persist(runner)
        avatars.createDefault(runner.id)
        val start = OffsetDateTime.now()
        val session = LeagueSession(tier = em.getReference(LeagueTier::class.java, LeagueTierType.BRONZE.id),
            startDatetime = start, endDatetime = start.plusWeeks(1))
        em.persist(session)
        em.persist(LeagueParticipant(leagueSession = session, user = runner))
        em.flush()
        fun rows() = participants.findRankingRows(session.id)
        fun friendRows() = participants.findCurrentAvatarRows(listOf(runner.id))
        assertTrue(rows().any { it.itemId != null })
        assertTrue(friendRows().any { it.itemId != null })
        jdbc.update("UPDATE user_item SET expire_datetime='2020-01-01' WHERE user_id=?", runner.id)
        val result = rows()
        assertEquals(setOf(runner.id), result.map { it.userId }.toSet())
        assertTrue(result.all { it.itemId == null })
        val friends = friendRows()
        assertEquals(setOf(runner.id), friends.map { it.userId }.toSet())
        assertTrue(friends.all { it.itemId == null })
    }

    @Test
    @Transactional
    fun `history keeps season order when an older season has a higher participant id`() {
        val user = User(0)
        val tier = em.getReference(LeagueTier::class.java, LeagueTierType.BRONZE.id)
        val start = OffsetDateTime.parse("2026-10-04T15:00:00Z")
        val older = LeagueSession(tier = tier, startDatetime = start, endDatetime = start.plusWeeks(1)).apply { finalize() }
        val newer = LeagueSession(tier = tier, startDatetime = start.plusWeeks(1), endDatetime = start.plusWeeks(2)).apply { finalize() }
        em.persist(user)
        em.persist(older)
        em.persist(newer)
        val recent = LeagueParticipant(leagueSession = newer, user = user)
        val earlier = LeagueParticipant(leagueSession = older, user = user)
        em.persist(recent)
        em.persist(earlier)
        em.persist(LeagueParticipant(leagueSession = newer, isBot = true))
        em.flush()

        SecurityContextHolder.getContext().authentication = TestingAuthenticationToken("runner", null).apply {
            details = AuthenticationVo(user.id)
        }
        try {
            val controller = LeagueController(league)
            val first = controller.getHistory(null, 1)
            val last = controller.getHistory(first.nextCursor, 1)
            assertEquals(recent.id, first.histories.single().id)
            assertEquals(2, first.histories.single().totalParticipants)
            assertEquals(recent.id, first.nextCursor)
            assertEquals(earlier.id, last.histories.single().id)
            assertEquals(1, last.histories.single().totalParticipants)
            assertFalse(last.hasMore)
        } finally {
            SecurityContextHolder.clearContext()
        }
    }

    @Test
    @Transactional
    fun `a tier change after joining does not split this week's distance across sessions`() {
        val runner = User(0).also(em::persist)
        val now = OffsetDateTime.now(ZoneOffset.UTC)
        val joined = league.joinLeague(runner.id)
        jdbc.update("UPDATE user_league_info SET current_tier_id=? WHERE user_id=?", LeagueTierType.SILVER.id, runner.id)
        em.persist(RunningRecord(user = runner, distance = 1000, durationSec = 360,
            startDatetime = now.minusMinutes(6), endDatetime = now).apply {
            finishAcceptance(RunningAcceptanceStatus.ACCEPTED, true)
        })
        em.flush()
        em.clear()

        assertTrue(league.raiseCurrentLeagueDistance(runner.id))
        assertEquals(listOf(joined.id), jdbc.queryForList(
            "SELECT id FROM league_participant WHERE user_id=?", Long::class.java, runner.id))
        assertEquals(1000L, league.getCurrentLeague(runner.id)?.myDistance)
    }

    @Test
    fun `first join and first distance in an existing session share one profile and participant`() {
        val runner = User(0)
        val end = OffsetDateTime.now(ZoneOffset.UTC).withNano(0)
        val session = tx.execute {
            em.persist(runner)
            em.persist(RunningRecord(user = runner, distance = 1000, durationSec = 360,
                startDatetime = end.minusMinutes(6), endDatetime = end).apply {
                finishAcceptance(RunningAcceptanceStatus.ACCEPTED, true)
            })
            LeagueSession(tier = em.getReference(LeagueTier::class.java, LeagueTierType.BRONZE.id),
                startDatetime = end.minusHours(1), endDatetime = end.plusHours(1)).also(em::persist)
        }!!
        val executor = Executors.newFixedThreadPool(2)
        val barrier = CyclicBarrier(2)
        try {
            val join = executor.submit<Long> {
                barrier.await(5, TimeUnit.SECONDS)
                league.joinLeague(runner.id).id
            }
            val distance = executor.submit<Boolean> {
                barrier.await(5, TimeUnit.SECONDS)
                league.raiseCurrentLeagueDistance(runner.id)
            }
            val participantId = join.get(10, TimeUnit.SECONDS)
            assertEquals(true, distance.get(10, TimeUnit.SECONDS))
            assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM user_league_info WHERE user_id=?", Int::class.java, runner.id))
            assertEquals(listOf(participantId), jdbc.queryForList(
                "SELECT id FROM league_participant WHERE user_id=?", Long::class.java, runner.id))
            assertEquals(1000L, league.getCurrentLeague(runner.id)?.myDistance)
        } finally {
            executor.shutdownNow()
            tx.executeWithoutResult {
                jdbc.update("DELETE FROM league_participant WHERE user_id=?", runner.id)
                jdbc.update("DELETE FROM league_session WHERE id=?", session.id)
                jdbc.update("DELETE FROM user_league_info WHERE user_id=?", runner.id)
                jdbc.update("DELETE FROM running_record WHERE user_id=?", runner.id)
                jdbc.update("DELETE FROM user WHERE id=?", runner.id)
            }
        }
    }

    @Test
    fun `simultaneous first runs share one weekly tier session and preserve both participants`() {
        val first = User(0)
        val second = User(0)
        val end = OffsetDateTime.now(ZoneOffset.UTC).withNano(0)
        tx.executeWithoutResult {
            listOf(first, second).forEach { runner ->
                em.persist(runner)
                em.persist(RunningRecord(user = runner, distance = 1000, durationSec = 360,
                    startDatetime = end.minusMinutes(6), endDatetime = end).apply {
                    finishAcceptance(RunningAcceptanceStatus.ACCEPTED, true)
                })
            }
        }
        val executor = Executors.newFixedThreadPool(2)
        val barrier = CyclicBarrier(2)
        try {
            val jobs = listOf(first, second).map { runner ->
                executor.submit<Boolean> {
                    barrier.await(5, TimeUnit.SECONDS)
                    league.raiseCurrentLeagueDistance(runner.id)
                }
            }
            assertEquals(listOf(true, true), jobs.map { it.get(10, TimeUnit.SECONDS) })
            assertFalse(league.raiseCurrentLeagueDistance(first.id))
            val sessions = jdbc.queryForList(
                "SELECT session_id FROM league_participant WHERE user_id IN (?, ?) AND total_distance = 1000",
                Long::class.java, first.id, second.id)
            assertEquals(2, sessions.size)
            assertEquals(1, sessions.distinct().size)
        } finally {
            executor.shutdownNow()
            tx.executeWithoutResult {
                val sessionIds = jdbc.queryForList("SELECT session_id FROM league_participant WHERE user_id IN (?, ?)",
                    Long::class.java, first.id, second.id)
                jdbc.update("DELETE FROM league_participant WHERE user_id IN (?, ?)", first.id, second.id)
                sessionIds.distinct().forEach { id ->
                    jdbc.update("DELETE FROM league_session WHERE id=? AND NOT EXISTS (SELECT 1 FROM league_participant WHERE session_id=?)", id, id)
                }
                jdbc.update("DELETE FROM user_league_info WHERE user_id IN (?, ?)", first.id, second.id)
                jdbc.update("DELETE FROM running_record WHERE user_id IN (?, ?)", first.id, second.id)
                jdbc.update("DELETE FROM user WHERE id IN (?, ?)", first.id, second.id)
            }
        }
    }
}

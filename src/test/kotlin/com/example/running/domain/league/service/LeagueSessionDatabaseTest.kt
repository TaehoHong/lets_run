package com.example.running.domain.league.service

import com.example.running.domain.avatar.service.AvatarEquipmentDatabaseTest
import com.example.running.domain.league.repository.LeagueRankRepository
import com.example.running.domain.league.repository.LeagueSessionRepository
import com.example.running.domain.running.entity.RunningRecord
import com.example.running.domain.running.enums.RunningAcceptanceStatus
import com.example.running.domain.running.repository.RunningRecordRepository
import com.example.running.domain.user.entity.User
import com.example.running.domain.user.repository.UserRepository
import jakarta.persistence.EntityManager
import jakarta.persistence.PersistenceContext
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.context.annotation.Configuration
import org.springframework.context.annotation.Import
import org.springframework.data.jpa.repository.config.EnableJpaRepositories
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig
import org.springframework.transaction.support.TransactionTemplate
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.concurrent.CyclicBarrier
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.test.assertEquals
import kotlin.test.assertFalse

@EnabledIfEnvironmentVariable(named = "AVATAR_EQUIPMENT_TEST_DB_URL", matches = "jdbc:mariadb://127[.]0[.]0[.]1:[0-9]+/test_avatar")
@SpringJUnitConfig(LeagueSessionDatabaseTest.Config::class)
class LeagueSessionDatabaseTest @Autowired constructor(
    private val league: LeagueService,
    private val jdbc: JdbcTemplate,
    private val tx: TransactionTemplate,
) {
    @Configuration
    @EnableJpaRepositories(basePackageClasses = [LeagueSessionRepository::class, UserRepository::class,
        RunningRecordRepository::class])
    @Import(AvatarEquipmentDatabaseTest.Config::class, LeagueService::class, LeagueSessionService::class,
        UserLeagueInfoService::class, LeagueParticipantService::class, LeagueRankChangeService::class,
        LeagueRankRepository::class)
    class Config

    @PersistenceContext private lateinit var em: EntityManager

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

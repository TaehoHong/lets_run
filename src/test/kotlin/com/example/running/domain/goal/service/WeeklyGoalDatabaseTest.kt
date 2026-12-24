package com.example.running.domain.goal.service

import com.example.running.domain.avatar.service.AvatarEquipmentDatabaseTest
import com.example.running.domain.goal.enums.WeeklyGoalType.DAYS
import com.example.running.domain.goal.enums.WeeklyGoalType.DISTANCE
import com.example.running.domain.league.repository.LeagueSessionRepository
import com.example.running.domain.league.service.LeagueSessionService
import com.example.running.domain.notification.repository.NotificationRepository
import com.example.running.domain.running.entity.RunningRecord
import com.example.running.domain.running.enums.RunningAcceptanceStatus
import com.example.running.domain.running.enums.RunningAcceptanceStatus.ACCEPTED
import com.example.running.domain.running.enums.RunningAcceptanceStatus.DUPLICATE
import com.example.running.domain.running.enums.RunningAcceptanceStatus.PERSONAL_ONLY
import com.example.running.domain.running.enums.RunningRecordSource.LIVE
import com.example.running.domain.running.repository.RunningRecordRepository
import com.example.running.domain.user.entity.User
import com.example.running.domain.user.repository.UserConfigurationRepository
import com.example.running.domain.user.service.UserConfigurationService
import com.example.running.exception.ApiException
import jakarta.persistence.EntityManager
import jakarta.persistence.PersistenceContext
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.context.annotation.Import
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.data.jpa.repository.config.EnableJpaRepositories
import org.springframework.jdbc.UncategorizedSQLException
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig
import org.springframework.transaction.support.TransactionTemplate
import java.time.LocalDate
import java.time.OffsetDateTime
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

@EnabledIfEnvironmentVariable(named = "AVATAR_EQUIPMENT_TEST_DB_URL", matches = "jdbc:mariadb://127[.]0[.]0[.]1:[0-9]+/test_avatar")
@SpringJUnitConfig(WeeklyGoalDatabaseTest.Config::class)
class WeeklyGoalDatabaseTest @Autowired constructor(
    private val goals: WeeklyGoalService,
    private val configurations: UserConfigurationService,
    private val jdbc: JdbcTemplate,
    private val tx: TransactionTemplate,
) {
    @Configuration
    @EnableJpaRepositories(basePackageClasses = [LeagueSessionRepository::class, UserConfigurationRepository::class,
        RunningRecordRepository::class])
    @Import(AvatarEquipmentDatabaseTest.Config::class, WeeklyGoalService::class, UserConfigurationService::class,
        NotificationRepository::class)
    class Config {
        @Bean fun sessions(repo: LeagueSessionRepository): LeagueSessionService = FixedSeasonService(repo)
    }

    open class FixedSeasonService(repo: LeagueSessionRepository) : LeagueSessionService(repo) {
        override fun calculateSeasonPeriod(reference: OffsetDateTime) = super.calculateSeasonPeriod(MONDAY_START)
    }

    @PersistenceContext private lateinit var em: EntityManager
    private var runner = 0L

    @BeforeEach
    fun setup() {
        runner = checkNotNull(tx.execute { User(0).apply { updateProfile("Runner", null) }.also(em::persist).id })
    }

    @AfterEach
    fun cleanup() {
        jdbc.update("DELETE FROM user_configuration WHERE user_id = ?", runner)
        jdbc.update("DELETE FROM running_record WHERE user_id = ?", runner)
        jdbc.update("DELETE FROM user WHERE id = ?", runner)
    }

    @Test
    fun `reading an unset goal does not create a configuration`() {
        val goal = goals.get(runner)
        assertNull(goal.goalType)
        assertNull(goal.goalValue)
        assertEquals(LocalDate.parse("2026-12-14"), goal.weekStart)
        assertEquals(LocalDate.parse("2026-12-20"), goal.weekEnd)
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM user_configuration WHERE user_id = ?",
            Int::class.java, runner))
    }

    @Test
    fun `progress uses the league week and counts only accepted runs`() {
        run(1000, MONDAY_START)
        run(500, MONDAY_START.plusHours(3))
        run(2500, SUNDAY_END, pointEligible = false)
        run(9000, SUNDAY_END.plusSeconds(1))
        run(9000, MONDAY_START.plusDays(2), PERSONAL_ONLY)
        run(9000, MONDAY_START.plusDays(3), DUPLICATE)
        run(0, MONDAY_START.plusDays(4))

        val goal = goals.get(runner)
        assertEquals(2, goal.runDays)
        assertEquals(4000, goal.distance)
        assertEquals(1, goal.streakWeeks)
    }

    @Test
    fun `only point eligible weeks extend the streak and earn a rest pass`() {
        run(5_000, MONDAY_START.minusWeeks(3), pointEligible = false)
        (0L..2L).forEach { run(500, MONDAY_START.minusWeeks(it)) }

        val goal = goals.get(runner)
        assertEquals(3, goal.streakWeeks)
        assertEquals(false, goal.hasRestPass)

        run(500, MONDAY_START.minusWeeks(3).plusDays(1))
        val repaired = goals.get(runner)
        assertEquals(4, repaired.streakWeeks)
        assertTrue(repaired.hasRestPass)
    }

    @Test
    fun `a rest pass holds the streak and a late upload repairs the missed week`() {
        (2L..5L).forEach { run(1000, MONDAY_START.minusWeeks(it)) }
        run(1000, MONDAY_START.minusWeeks(1), pointEligible = false)
        val rested = goals.get(runner)
        assertEquals(4, rested.streakWeeks)
        assertTrue(rested.restedLastWeek)

        run(1000, MONDAY_START.minusSeconds(1))
        val repaired = goals.get(runner)
        assertEquals(5, repaired.streakWeeks)
        assertTrue(repaired.hasRestPass)
        assertEquals(false, repaired.restedLastWeek)
    }

    @Test
    fun `a goal can change kind while unrelated settings are kept`() {
        configurations.update(runner, healthImportEnabled = true, language = "ja")
        assertEquals(3, goals.update(runner, DAYS, 3).goalValue)
        val goal = goals.update(runner, DISTANCE, 7500)
        assertEquals(DISTANCE, goal.goalType)
        assertEquals(goal, goals.get(runner))
        configurations.update(runner, healthImportEnabled = false)
        assertEquals(7500, goals.get(runner).goalValue)
        assertEquals("ja", configurations.getOrCreate(runner).language)
    }

    @Test
    fun `out of range goals are rejected by the service and the schema`() {
        listOf(DAYS to 0, DAYS to 8, DISTANCE to 0, DISTANCE to 150, DISTANCE to 1_000_000).forEach { (type, value) ->
            assertFailsWith<ApiException> { goals.update(runner, type, value) }
        }
        configurations.getOrCreate(runner)
        listOf("'DAYS', weekly_goal_value = NULL", "NULL, weekly_goal_value = 3", "'DAYS', weekly_goal_value = 8",
            "'STEPS', weekly_goal_value = 3").forEach { values ->
            val error = assertFailsWith<Exception> {
                jdbc.update("UPDATE user_configuration SET weekly_goal_type = $values WHERE user_id = ?", runner)
            }
            assertTrue(error is DataIntegrityViolationException || error is UncategorizedSQLException)
        }
    }

    private fun run(
        distance: Int, end: OffsetDateTime, status: RunningAcceptanceStatus = ACCEPTED, pointEligible: Boolean = true,
    ) {
        tx.executeWithoutResult {
            em.persist(RunningRecord(user = em.getReference(User::class.java, runner), distance = distance,
                durationSec = 360, startDatetime = end.minusMinutes(6), endDatetime = end, source = LIVE)
                .apply { finishAcceptance(status, pointEligible) })
        }
    }

    private companion object {
        val MONDAY_START: OffsetDateTime = OffsetDateTime.parse("2026-12-13T15:00:00Z")
        val SUNDAY_END: OffsetDateTime = OffsetDateTime.parse("2026-12-20T14:59:59Z")
    }
}

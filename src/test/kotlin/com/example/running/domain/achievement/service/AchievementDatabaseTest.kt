package com.example.running.domain.achievement.service

import com.example.running.domain.achievement.controller.dto.NewAchievementResponse
import com.example.running.domain.achievement.repository.AchievementCountRepository
import com.example.running.domain.achievement.repository.AchievementRepository
import com.example.running.domain.avatar.service.AvatarEquipmentDatabaseTest
import com.example.running.domain.notification.repository.NotificationRepository
import com.example.running.domain.point.repository.UserPointRepository
import com.example.running.domain.point.service.UserPointHistoryService
import com.example.running.domain.point.service.UserPointService
import com.example.running.domain.running.entity.RunningRecord
import com.example.running.domain.running.enums.RunningAcceptanceStatus
import com.example.running.domain.running.enums.RunningAcceptanceStatus.ACCEPTED
import com.example.running.domain.running.enums.RunningAcceptanceStatus.PERSONAL_ONLY
import com.example.running.domain.running.enums.RunningRecordSource.LIVE
import com.example.running.domain.running.repository.RunningRecordRepository
import com.example.running.domain.running.service.RunningRecordService
import com.example.running.domain.running.service.RunningValidationService
import com.example.running.domain.shoe.entity.Shoe
import com.example.running.domain.shoe.repository.ShoeRepository
import com.example.running.domain.shoe.service.ShoeService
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
import org.springframework.context.annotation.Configuration
import org.springframework.context.annotation.Import
import org.springframework.data.jpa.repository.config.EnableJpaRepositories
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig
import org.springframework.transaction.support.TransactionTemplate
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.concurrent.Callable
import java.util.concurrent.CyclicBarrier
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@EnabledIfEnvironmentVariable(named = "AVATAR_EQUIPMENT_TEST_DB_URL", matches = "jdbc:mariadb://127[.]0[.]0[.]1:[0-9]+/test_avatar")
@SpringJUnitConfig(AchievementDatabaseTest.Config::class)
class AchievementDatabaseTest @Autowired constructor(
    private val achievements: AchievementService,
    private val records: RunningRecordService,
    private val titles: TitleService,
    private val jdbc: JdbcTemplate,
    private val tx: TransactionTemplate,
) {
    @Configuration
    @EnableJpaRepositories(basePackageClasses = [AchievementRepository::class, UserConfigurationRepository::class,
        RunningRecordRepository::class, ShoeRepository::class, UserPointRepository::class])
    @Import(AvatarEquipmentDatabaseTest.Config::class, AchievementService::class, TitleService::class,
        AchievementProgressService::class, AchievementCountRepository::class, UserConfigurationService::class,
        NotificationRepository::class, UserPointService::class, UserPointHistoryService::class,
        RunningRecordService::class, RunningValidationService::class, ShoeService::class)
    class Config

    @PersistenceContext private lateinit var em: EntityManager
    private val now = OffsetDateTime.now(ZoneOffset.UTC).withNano(0)
    private var runner = 0L
    private var other = 0L

    @BeforeEach
    fun setup() {
        runner = person("Runner")
        other = person("Other")
    }

    @AfterEach
    fun cleanup() {
        for (id in listOf(runner, other)) {
            listOf("user_title", "user_achievement", "user_point_history", "user_point", "user_configuration",
                "running_record", "shoe", "league_participant").forEach {
                jdbc.update("DELETE FROM $it WHERE user_id = ?", id)
            }
            jdbc.update("DELETE FROM user WHERE id = ?", id)
        }
    }

    @Test
    fun `the seeded catalog matches the approved plan`() {
        assertEquals(57, count("SELECT COUNT(*) FROM achievement"))
        assertEquals(125_300, count("SELECT SUM(reward_point) FROM achievement"))
        assertEquals(16, count("SELECT COUNT(*) FROM title"))
        assertEquals(0, count("SELECT COUNT(*) FROM title t WHERE NOT EXISTS " +
            "(SELECT 1 FROM title_requirement r WHERE r.title_id = t.id)"))
        assertEquals(19, count("SELECT COUNT(*) FROM title_requirement r JOIN title t ON t.id = r.title_id " +
            "WHERE t.name = '리그 마스터'"))
        assertEquals(50, count("SELECT COUNT(*) FROM achievement WHERE category_id <> 10"))
    }

    @Test
    fun `a first 5 km run pays 900 points once with its meta achievement and first title`() {
        run(5_000)
        assertTrue(achievements.getMine(runner).hasPending)

        val first = achievements.check(runner)
        assertEquals(listOf(NewAchievementResponse("RUNNING_COUNT", 1, 1), NewAchievementResponse("RUNNING_SINGLE", 1, 3_000),
            NewAchievementResponse("RUNNING_SINGLE", 2, 5_000), NewAchievementResponse("ACHIEVEMENT_META", 1, 1)),
            first.achievements)
        assertEquals(900, first.rewardPoint)
        assertEquals(900, first.totalPoint)
        assertEquals(listOf("새싹 러너"), first.titles)

        val second = achievements.check(runner)
        assertTrue(second.achievements.isEmpty() && second.titles.isEmpty())
        assertEquals(900, second.totalPoint)
        assertEquals(1, count("SELECT COUNT(*) FROM user_point_history WHERE user_id = $runner AND point_type_id = 6"))
        val mine = achievements.getMine(runner)
        assertEquals(4, mine.achievedCount)
        assertEquals(57, mine.totalCount)
        assertFalse(mine.hasPending)
        assertEquals("새싹 러너", mine.categories.single { it.code == "RUNNING_COUNT" }.stages.first().title)
    }

    @Test
    fun `short runs, unrewarded imports and free items do not advance achievements`() {
        val shoe = shoe()
        repeat(12) { run(500, shoe = shoe, daysAgo = it.toLong()) }
        run(42_000, eligible = false)
        run(42_000, status = PERSONAL_ONLY)
        jdbc.update("INSERT INTO user_point_history (user_id, point_type_id, point) VALUES (?, 2, 0), (?, 2, -1000)",
            runner, runner)
        val values = achievements.getMine(runner).categories.associate { it.code to it.value }
        assertEquals(6_000, values["RUNNING_DISTANCE"])
        assertEquals(0, values["RUNNING_COUNT"])
        assertEquals(500, values["RUNNING_SINGLE"])
        assertEquals(0, values["SHOE"])
        assertEquals(1, values["AVATAR_ITEM"])
    }

    @Test
    fun `weekly achievement ignores pre-cutoff weeks and counts eligible runs below one kilometre`() {
        run(5_000, daysAgo = 21, eligible = false)
        (0L..2L).forEach { run(500, daysAgo = it * 7) }
        val streak = achievements.getMine(runner).categories.single { it.code == "WEEKLY_STREAK" }
        assertEquals(3L, streak.value)
        assertTrue(achievements.check(runner).achievements.none { it.code == "WEEKLY_STREAK" })

        run(500, daysAgo = 21)
        assertTrue("작심삼일 탈출" in achievements.check(runner).titles)
    }

    @Test
    fun `shoes count once each and a past streak still counts after it broke`() {
        val shoes = List(3) { shoe() }
        shoes.forEach { run(1_000, shoe = it) }
        run(1_000, shoe = shoes[0])
        (10L..13L).forEach { run(1_000, daysAgo = it * 7) }
        val values = achievements.getMine(runner).categories.associate { it.code to it.value }
        assertEquals(3, values["SHOE"])
        assertEquals(4, values["WEEKLY_STREAK"])
        assertTrue("작심삼일 탈출" in achievements.check(runner).titles)
    }

    @Test
    fun `only one initial shoe wins and concurrent checks pay the third shoe once`() {
        val first = shoe()
        run(1_000, first)
        run(1_000, shoe())
        val record = run(1_000)
        val choices = listOf(shoe(), shoe())
        val before = achievements.check(runner)
        fun shoeCount() = achievements.getMine(runner).categories.single { it.code == "SHOE" }.value
        assertEquals(2L, shoeCount())
        assertFalse(achievements.getMine(runner).hasPending)

        val barrier = CyclicBarrier(2)
        val executor = Executors.newFixedThreadPool(2)
        try {
            val results = choices.map { id ->
                executor.submit(Callable {
                    barrier.await(5, TimeUnit.SECONDS)
                    val saved = records.updateShoe(runner, record, id, onlyIfUnlinked = true)
                    saved.shoeId to achievements.check(runner).rewardPoint
                })
            }.map { it.get(10, TimeUnit.SECONDS) }
            val winner = checkNotNull(results.map { it.first }.distinct().single())
            assertTrue(winner in choices)
            assertEquals(listOf(0, 200), results.map { it.second }.sorted())
            assertEquals(before.totalPoint + 200, count("SELECT point FROM user_point WHERE user_id = $runner"))
            assertEquals(3L, shoeCount())
            assertEquals(1_000, count("SELECT total_distance FROM shoe WHERE id = $winner"))

            records.updateShoe(runner, record, first)
            val replay = records.updateShoe(runner, record, winner, onlyIfUnlinked = true)
            assertEquals(first, replay.shoeId)
            assertEquals(2L, shoeCount())
            assertEquals(0, count("SELECT total_distance FROM shoe WHERE id = $winner"))
            assertEquals(2_000, count("SELECT total_distance FROM shoe WHERE id = $first"))
            records.updateShoe(runner, record, winner)
            assertEquals(0, achievements.check(runner).rewardPoint)
        } finally { executor.shutdownNow() }
    }

    @Test
    fun `a replay racing an uncommitted detail edit keeps the edit and grants no third shoe`() {
        val worn = shoe()
        val suggested = shoe()
        run(1_000, worn)
        run(1_000, shoe())
        val record = run(5_000)
        val before = achievements.check(runner)
        val executor = Executors.newSingleThreadExecutor()
        val barrier = CyclicBarrier(2)
        try {
            val replay = checkNotNull(tx.execute {
                records.updateShoe(runner, record, worn)
                executor.submit(Callable {
                    // A second connection cannot see the detail transaction's uncommitted write.
                    val preview = records.getDto(runner, record)
                    barrier.await(5, TimeUnit.SECONDS)
                    val saved = records.updateShoe(runner, record, suggested, onlyIfUnlinked = true)
                    preview.shoeId to saved.shoeId
                }).also { barrier.await(5, TimeUnit.SECONDS) }
            })
            assertEquals(null to worn, replay.get(10, TimeUnit.SECONDS))
            assertEquals(6_000, count("SELECT total_distance FROM shoe WHERE id = $worn"))
            assertEquals(0, count("SELECT total_distance FROM shoe WHERE id = $suggested"))
            assertEquals(before.totalPoint, achievements.check(runner).totalPoint)
            assertEquals(2L, achievements.getMine(runner).categories.single { it.code == "SHOE" }.value)
        } finally { executor.shutdownNow() }
    }

    @Test
    fun `rolled back shoe changes do not affect distance or the next achievement check`() {
        val record = run(1_000)
        val choice = shoe()
        run(999, shoe())
        achievements.check(runner)
        tx.executeWithoutResult {
            records.updateShoe(runner, record, choice, onlyIfUnlinked = true)
            assertEquals(1_000, count("SELECT total_distance FROM shoe WHERE id = $choice"))
            it.setRollbackOnly()
        }
        assertEquals(0, count("SELECT total_distance FROM shoe WHERE id = $choice"))
        assertEquals(0, achievements.check(runner).rewardPoint)
        records.updateShoe(runner, record, choice, onlyIfUnlinked = true)
        assertEquals(100, achievements.check(runner).rewardPoint)
    }

    @Test
    fun `league results count finished weeks of this runner`() {
        val session = jdbc.queryForList("SELECT id FROM league_session LIMIT 1", Long::class.java).firstOrNull() ?: run {
            jdbc.update("INSERT INTO league_session (tier_id, start_datetime, end_datetime) VALUES (1, ?, ?)",
                now.minusDays(7).toLocalDateTime(), now.toLocalDateTime())
            count("SELECT MAX(id) FROM league_session").toLong()
        }
        fun result(user: Long, rank: Int, status: String, distance: Int = 1000) = jdbc.update("""
            INSERT INTO league_participant (session_id, user_id, total_distance, final_rank, promotion_status)
            VALUES (?, ?, ?, ?, ?)""", session, user, distance, rank, status)
        jdbc.execute("SET unique_checks = 0")
        result(runner, 1, "PROMOTED")
        result(other, 1, "PROMOTED")
        val values = achievements.getMine(runner).categories.associate { it.code to it.value }
        assertEquals(1, values["LEAGUE_PROMOTION"])
        assertEquals(1, values["LEAGUE_PODIUM"])
        assertEquals(1, values["LEAGUE_CHAMPION"])
        assertEquals(0, values["LEAGUE_REBIRTH"])
    }

    @Test
    fun `parallel checks grant and pay once`() {
        run(5_000)
        val barrier = CyclicBarrier(4)
        val executor = Executors.newFixedThreadPool(4)
        try {
            val results = executor.invokeAll(List(4) { Callable { barrier.await(); achievements.check(runner) } })
                .map { it.get() }
            assertEquals(1, results.count { it.rewardPoint == 900 })
            assertEquals(3, results.count { it.rewardPoint == 0 })
        } finally { executor.shutdownNow() }
        assertEquals(900, count("SELECT point FROM user_point WHERE user_id = $runner"))
        assertEquals(4, count("SELECT COUNT(*) FROM user_achievement WHERE user_id = $runner"))
    }

    @Test
    fun `a runner shows one owned title or none and a hidden title stays hidden`() {
        run(5_000)
        achievements.check(runner)
        val sprout = titles.getMine(runner).single { it.isMain }
        assertEquals("새싹 러너", sprout.name)

        val locked = titles.getMine(runner).first { !it.isAcquired }
        assertFailsWith<ApiException> { titles.setMain(runner, locked.id) }
        assertFailsWith<ApiException> { titles.setMain(other, sprout.id) }
        assertTrue(titles.setMain(runner, null).none { it.isMain })

        repeat(19) { run(5_000, daysAgo = it / 5L) }
        assertEquals(listOf("한강 단골"), achievements.check(runner).titles)
        assertTrue(titles.getMine(runner).none { it.isMain })
        val shown = titles.setMain(runner, titles.getMine(runner).single { it.name == "한강 단골" }.id)
        assertEquals(listOf("한강 단골"), shown.filter { it.isMain }.map { it.name })
    }

    private fun count(sql: String): Int = checkNotNull(jdbc.queryForObject(sql, Int::class.java))

    private fun person(name: String): Long =
        checkNotNull(tx.execute { User(0).apply { updateProfile(name, null) }.also(em::persist).id })

    private fun shoe(): Long = checkNotNull(tx.execute {
        Shoe(user = em.getReference(User::class.java, runner), brand = "b", model = "m", targetDistance = null)
            .also(em::persist).id
    })

    private fun run(distance: Int, shoe: Long? = null, daysAgo: Long = 0, eligible: Boolean = true,
                    status: RunningAcceptanceStatus = ACCEPTED): Long {
        val end = now.minusDays(daysAgo)
        return checkNotNull(tx.execute {
            RunningRecord(user = em.getReference(User::class.java, runner),
                shoe = shoe?.let { em.getReference(Shoe::class.java, it) }, distance = distance, durationSec = 360,
                startDatetime = end.minusMinutes(6), endDatetime = end, source = LIVE)
                .apply { finishAcceptance(status, eligible) }.also(em::persist).id
        })
    }
}

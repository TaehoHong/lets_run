package com.example.running.domain.activitylog.service

import com.example.running.domain.activitylog.aspect.ActivityLogAspect
import com.example.running.domain.activitylog.aspect.RecordActivityLog
import com.example.running.domain.activitylog.entity.ActivityLog
import com.example.running.domain.activitylog.event.ActivityLogListener
import com.example.running.domain.activitylog.model.ActivityLogEvent
import com.example.running.domain.activitylog.model.ActivityLogType
import com.example.running.domain.activitylog.repository.ActivityLogRepository
import com.example.running.domain.auth.controller.dto.TokenResponse
import com.example.running.domain.avatar.service.IsolatedCatalogDatabase
import com.example.running.domain.running.service.dto.RunningRecordUpdateDto
import com.example.running.domain.running.service.dto.StartRunningDto
import com.example.running.domain.user.repository.UserRepository
import com.querydsl.jpa.impl.JPAQueryFactory
import jakarta.persistence.EntityManager
import jakarta.persistence.EntityManagerFactory
import jakarta.persistence.PersistenceContext
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.context.annotation.EnableAspectJAutoProxy
import org.springframework.context.annotation.Import
import org.springframework.data.jpa.repository.config.EnableJpaRepositories
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate
import org.springframework.orm.jpa.JpaTransactionManager
import org.springframework.orm.jpa.LocalContainerEntityManagerFactoryBean
import org.springframework.orm.jpa.vendor.HibernateJpaVendorAdapter
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig
import org.springframework.transaction.annotation.EnableTransactionManagement
import org.springframework.transaction.support.TransactionTemplate
import java.time.LocalDateTime
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

@SpringJUnitConfig(ActivityLogDatabaseTest.Config::class)
@EnabledIfEnvironmentVariable(named = "AVATAR_EQUIPMENT_TEST_DB_URL", matches = ".+")
class ActivityLogDatabaseTest @Autowired constructor(
    private val jdbc: JdbcTemplate,
    private val transactions: TransactionTemplate,
    private val writer: ActivityLogService,
    private val retention: ActivityLogRetentionService,
    private val serverActivity: ServerActivity,
) {
    @PersistenceContext private lateinit var entityManager: EntityManager

    @Configuration
    @EnableTransactionManagement
    @EnableAspectJAutoProxy(proxyTargetClass = true)
    @EnableJpaRepositories(basePackageClasses = [UserRepository::class])
    @Import(ActivityLogAspect::class, ActivityLogListener::class, ActivityLogRepository::class,
        ActivityLogService::class, ActivityLogRetentionService::class)
    class Config {
        @Bean fun source() = IsolatedCatalogDatabase.source
        @Bean fun jdbc() = JdbcTemplate(source())
        @Bean fun named() = NamedParameterJdbcTemplate(source())
        @Bean fun entityManagerFactory() = LocalContainerEntityManagerFactoryBean().apply {
            dataSource = source()
            setPackagesToScan("com.example.running.domain")
            jpaVendorAdapter = HibernateJpaVendorAdapter()
            setJpaPropertyMap(mapOf("hibernate.hbm2ddl.auto" to "none", "hibernate.jdbc.time_zone" to "UTC",
                "hibernate.physical_naming_strategy" to "org.hibernate.boot.model.naming.CamelCaseToUnderscoresNamingStrategy"))
        }
        @Bean fun transactionManager(factory: EntityManagerFactory) = JpaTransactionManager(factory)
        @Bean fun transactions(manager: JpaTransactionManager) = TransactionTemplate(manager)
        @Bean fun queries(em: EntityManager) = JPAQueryFactory(em)
        @Bean fun serverActivity() = ServerActivity()
    }

    open class ServerActivity {
        @RecordActivityLog(ActivityLogType.LOGIN)
        open fun login(userId: Long) = TokenResponse(userId, "fixture", "access", "refresh")

        @RecordActivityLog(ActivityLogType.RUN_START)
        open fun start(userId: Long) = StartRunningDto(userId + 1)

        @RecordActivityLog(ActivityLogType.RUN_FINISH)
        open fun finish(update: RunningRecordUpdateDto) = update.runningRecordId

        @RecordActivityLog(ActivityLogType.ITEM_PURCHASE)
        open fun purchase(userId: Long, charged: Boolean) = charged

        @RecordActivityLog(ActivityLogType.ITEM_EQUIP)
        open fun equip(userId: Long, avatarId: Long, itemIds: List<Long>) = Unit
    }

    @BeforeEach
    fun fixture() {
        jdbc.update("INSERT INTO `user` (id, nickname, authority_type) VALUES (?, 'activity-log-first', 'U'), (?, 'activity-log-second', 'U')",
            MEMBER, OTHER)
    }

    @AfterEach
    fun clean() {
        jdbc.update("DELETE FROM activity_log WHERE user_id IN (?, ?)", MEMBER, OTHER)
        jdbc.update("DELETE FROM `user` WHERE id IN (?, ?)", MEMBER, OTHER)
    }

    @Test
    fun `server aspect writes only after a successful transaction`() {
        transactions.executeWithoutResult { transaction ->
            serverActivity.login(MEMBER)
            assertEquals(0L, count(MEMBER))
            transaction.setRollbackOnly()
        }
        assertEquals(0L, count(MEMBER))
        transactions.executeWithoutResult {
            serverActivity.login(MEMBER)
            assertEquals(0L, count(MEMBER))
        }
        assertEquals("LOGIN", jdbc.queryForObject("SELECT event_type FROM activity_log WHERE user_id = ?", String::class.java, MEMBER))
        serverActivity.login(OTHER)
        assertEquals(1L, count(OTHER))
    }

    @Test
    fun `typed server advice records each successful activity outside a transaction`() {
        val record = serverActivity.start(MEMBER)
        serverActivity.finish(RunningRecordUpdateDto(MEMBER, record.id))
        serverActivity.finish(RunningRecordUpdateDto(MEMBER, record.id))
        serverActivity.purchase(MEMBER, charged = false)
        serverActivity.purchase(MEMBER, charged = true)
        serverActivity.equip(MEMBER, 5, emptyList())
        serverActivity.equip(MEMBER, 5, listOf(11))
        assertEquals(listOf("RUN_START", "RUN_FINISH", "ITEM_PURCHASE", "ITEM_EQUIP"),
            jdbc.queryForList("SELECT event_type FROM activity_log WHERE user_id = ? ORDER BY id", String::class.java, MEMBER))
    }

    @Test
    fun `app batches write once per active member without a configured list`() {
        val eventId = UUID.randomUUID()
        val batch = listOf(
            ActivityLogEvent(ActivityLogType.RUN_PAUSE, eventId),
            ActivityLogEvent(ActivityLogType.RUN_RESUME, eventId),
        )
        val recordedAt = LocalDateTime.parse("2026-12-14T05:00:00")
        writer.saveAll(MEMBER, batch, recordedAt)
        writer.saveAll(MEMBER, batch, recordedAt)
        writer.saveAll(OTHER, batch, recordedAt)
        assertEquals(2L, count(OTHER))
        assertEquals(2L, count(MEMBER))
        val logs = transactions.execute {
            entityManager.createQuery("select log from ActivityLog log where log.userId = :userId order by log.id", ActivityLog::class.java)
                .setParameter("userId", MEMBER).resultList
        }.orEmpty()
        assertEquals(listOf(ActivityLogType.RUN_PAUSE, ActivityLogType.RUN_RESUME), logs.map { it.type })
        assertEquals(batch.map { it.key }, logs.map { it.eventId })
    }

    @Test
    fun `membership has no expiry and withdrawal retains logs until the precise one year boundary`() {
        val recordedAt = LocalDateTime.parse("2020-03-01T12:30:00")
        val withdrawnAt = LocalDateTime.parse("2024-02-29T12:30:00.123456")
        val expires = LocalDateTime.parse("2025-02-28T12:30:00.123456")
        writer.saveAll(MEMBER, listOf(ActivityLogEvent(ActivityLogType.LOGIN, UUID.randomUUID())), recordedAt)
        assertNull(expiry())
        retention.purgeExpired(withdrawnAt)
        assertEquals(1L, count(MEMBER))

        transactions.executeWithoutResult { status ->
            withdraw(withdrawnAt)
            status.setRollbackOnly()
        }
        assertNull(expiry())
        transactions.executeWithoutResult { withdraw(withdrawnAt) }

        writer.saveAll(MEMBER, listOf(ActivityLogEvent(ActivityLogType.LOGIN, UUID.randomUUID())), withdrawnAt)
        assertEquals(1L, count(MEMBER))
        assertEquals(expires, expiry())
        retention.purgeExpired(expires.minusNanos(1_000))
        assertEquals(1L, count(MEMBER))
        retention.purgeExpired(expires)
        assertEquals(0L, count(MEMBER))
    }

    @Test
    fun `a log batch waiting for withdrawal cannot save after the member is disabled`() {
        val now = LocalDateTime.parse("2026-12-14T05:00:00")
        writer.saveAll(MEMBER, listOf(ActivityLogEvent(ActivityLogType.LOGIN, UUID.randomUUID())), now)
        val withdrawalLocked = CountDownLatch(1)
        val writerStarted = CountDownLatch(1)
        val commitWithdrawal = CountDownLatch(1)
        val tasks = Executors.newFixedThreadPool(2)
        try {
            val withdrawal = tasks.submit {
                transactions.executeWithoutResult {
                    withdraw(now)
                    withdrawalLocked.countDown()
                    check(commitWithdrawal.await(10, TimeUnit.SECONDS))
                }
            }
            assertTrue(withdrawalLocked.await(5, TimeUnit.SECONDS))
            val lateReport = tasks.submit {
                writerStarted.countDown()
                writer.saveAll(MEMBER, listOf(ActivityLogEvent(ActivityLogType.RUN_SHARE, UUID.randomUUID())), now)
            }
            assertTrue(writerStarted.await(5, TimeUnit.SECONDS))
            assertFailsWith<TimeoutException> { lateReport.get(250, TimeUnit.MILLISECONDS) }
            commitWithdrawal.countDown()
            withdrawal.get(5, TimeUnit.SECONDS)
            lateReport.get(5, TimeUnit.SECONDS)
            assertEquals(1L, count(MEMBER))
            assertEquals(now.plusYears(1), expiry())
        } finally {
            commitWithdrawal.countDown()
            tasks.shutdownNow()
            tasks.awaitTermination(5, TimeUnit.SECONDS)
        }
    }

    private fun withdraw(now: LocalDateTime) {
        jdbc.update("UPDATE `user` SET is_enabled = 0, is_deleted = 1 WHERE id = ?", MEMBER)
        retention.schedulePurgeOnWithdrawal(MEMBER, now)
    }

    private fun expiry() = jdbc.query(
        "SELECT purge_after_datetime FROM activity_log WHERE user_id = ?",
        { rs, _ -> rs.getObject(1, LocalDateTime::class.java) }, MEMBER,
    ).single()

    private fun count(id: Long) = jdbc.queryForObject("SELECT COUNT(*) FROM activity_log WHERE user_id = ?", Long::class.java, id)

    private companion object {
        const val MEMBER = 9_501_100L
        const val OTHER = 9_501_101L
    }
}

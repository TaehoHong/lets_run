package com.example.running.domain.notification.service

import com.example.running.domain.league.service.LeagueRankDropKind
import com.example.running.domain.league.service.LeagueRankDropped
import com.example.running.domain.notification.repository.*
import org.flywaydb.core.Flyway
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable
import org.springframework.context.annotation.AnnotationConfigApplicationContext
import org.springframework.core.task.TaskExecutor
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.datasource.DataSourceTransactionManager
import org.springframework.jdbc.datasource.DriverManagerDataSource
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.annotation.EnableTransactionManagement
import org.springframework.transaction.support.TransactionTemplate
import java.nio.file.Files
import java.nio.file.Path
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.UUID
import java.util.concurrent.Callable
import java.util.concurrent.CyclicBarrier
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.function.Supplier
import kotlin.test.*

/**
 * Real MariaDB only; no connection to the configured application DB.
 * NOTIFICATION_TEST_DB_URL=jdbc:mariadb://127.0.0.1:13406
 * NOTIFICATION_TEST_DB_PASSWORD=<isolated container root password> ./gradlew test --tests '*NotificationDatabaseTest'
 * Each test creates and drops its own notification_test_<uuid> schema.
 */
@EnabledIfEnvironmentVariable(named = "NOTIFICATION_TEST_DB_URL", matches = ".+")
class NotificationDatabaseTest {
    private val database = "notification_test_" + UUID.randomUUID().toString().replace("-", "")
    private lateinit var admin: JdbcTemplate
    private lateinit var jdbc: JdbcTemplate
    private lateinit var repository: NotificationRepository
    private lateinit var queue: NotificationPushRepository
    private lateinit var transaction: TransactionTemplate
    private val anchor = Instant.parse("2026-10-10T00:00:00Z")

    @BeforeEach
    fun setup() {
        val url = System.getenv("NOTIFICATION_TEST_DB_URL")
        require(url.matches(Regex("jdbc:mariadb://127\\.0\\.0\\.1:[0-9]+")))
        require(!url.endsWith(":3306") && !url.endsWith(":3395")) { "Use an isolated test server port" }
        val password = System.getenv("NOTIFICATION_TEST_DB_PASSWORD") ?: ""
        fun source(suffix: String) = DriverManagerDataSource("$url/$suffix", "root", password)
        admin = JdbcTemplate(source(""))
        admin.execute("CREATE DATABASE $database CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci")
        val source = source(database)
        jdbc = JdbcTemplate(source)
        jdbc.execute("CREATE TABLE user (id BIGINT UNSIGNED PRIMARY KEY, authority_type CHAR(1) NOT NULL DEFAULT 'U', is_enabled TINYINT(1) NOT NULL DEFAULT 1, is_deleted TINYINT(1) NOT NULL DEFAULT 0)")
        jdbc.execute("""CREATE TABLE user_configuration (
            user_id BIGINT UNSIGNED PRIMARY KEY,
            language VARCHAR(10) NOT NULL DEFAULT 'system',
            health_import_enabled TINYINT(1) NOT NULL DEFAULT 0,
            health_import_last_synced_at DATETIME NULL
        )""")
        jdbc.execute("CREATE TABLE league_participant (id BIGINT UNSIGNED PRIMARY KEY)")
        jdbc.execute("""CREATE TABLE running_record (
            user_id BIGINT UNSIGNED,
            start_datetime DATETIME NULL,
            end_datetime DATETIME,
            distance INT NOT NULL DEFAULT 0,
            is_end TINYINT(1),
            is_statistic_included TINYINT(1),
            point_awarded TINYINT(1) NOT NULL DEFAULT 0,
            point_eligible TINYINT(1) NOT NULL DEFAULT 0
        )""")
        jdbc.update("INSERT INTO user (id, authority_type) VALUES (7, 'U'), (8, 'A'), (9, 'U')")
        jdbc.update("INSERT INTO user_configuration (user_id, language) VALUES (7, 'ja'), (9, 'system')")
        Flyway.configure().dataSource(source).baselineOnMigrate(true).baselineVersion("1.5.0")
            // Partial notification fixture has no item catalog. Last notification migration adds ticket time.
            .target("1.11.0")
            .locations("filesystem:src/main/resources/db/migration").load().migrate()
        repository = NotificationRepository(jdbc)
        queue = NotificationPushRepository(jdbc)
        transaction = TransactionTemplate(DataSourceTransactionManager(source))
    }

    @AfterEach
    fun cleanup() {
        if (::admin.isInitialized) admin.execute("DROP DATABASE $database")
    }

    @Test
    fun `system notifications use an enabled language bundle and fall back to Korean`() {
        jdbc.update("INSERT INTO language (code, name) VALUES ('en', 'English'), ('fr', 'Français')")
        jdbc.update("INSERT INTO league_participant (id) VALUES (11)")
        val service = NotificationService(repository) { }
        transaction.executeWithoutResult { service.leagueResult(7, 11, 1234) }

        val en = service.inbox(7, "en", null, 20).single()
        assertEquals("League results are in", en.title)
        assertEquals("Your final rank was 1234.", en.body)
        val ja = service.inbox(7, "ja", null, 20).single()
        assertEquals("今回のリーグ最終順位は1234位です。結果を確認しましょう。", ja.body)
        val fr = service.inbox(7, "fr", null, 20).single()
        assertEquals("리그 결과가 나왔어요", fr.title)
        assertEquals("이번 리그 최종 순위는 1234위예요. 결과를 확인해보세요.", fr.body)
    }

    @Test
    fun `results reminders and notices queue through committed events and replays do not duplicate pushes`() {
        jdbc.update("INSERT INTO league_participant (id) VALUES (11)")
        repository.saveConfiguration(7, NotificationConfiguration(pushEnabled = true, timezone = "Asia/Seoul"))
        repository.bindDevice(7, UUID.randomUUID().toString(), "ExpoPushToken[enabled]", "IOS", repository.languageId("ko")!!)
        repository.bindDevice(9, UUID.randomUUID().toString(), "ExpoPushToken[opt-out]", "IOS", repository.languageId("ko")!!)
        // The most recent noon in Seoul keeps the reminder outside quiet hours whenever the test runs.
        val now = Instant.now().minus(3, ChronoUnit.HOURS).truncatedTo(ChronoUnit.DAYS).plus(3, ChronoUnit.HOURS)
        repository.recordCompletion(7, now.minus(49, ChronoUnit.HOURS))
        val reminder = repository.dueReminders(now).single()
        val tasks = mutableListOf<Runnable>()
        pushEventContext(tasks).use { context ->
            val service = context.getBean(NotificationService::class.java)
            val notice = service.createNotice(8, listOf(
                NotificationText("ko", "공지", "본문"), NotificationText("ja", "お知らせ", "本文")))
            transaction.executeWithoutResult { status ->
                service.leagueResult(7, 11, 3)
                status.setRollbackOnly()
            }
            assertTrue(tasks.isEmpty())

            transaction.executeWithoutResult {
                service.leagueResult(7, 11, 3)
                assertTrue(service.generateReminder(reminder, now))
                service.publishNotice(8, notice)
                assertTrue(tasks.isEmpty())
                assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM notification_push", Int::class.java))
            }
            assertEquals(3, tasks.size)
            assertEquals(5, jdbc.queryForObject("SELECT COUNT(*) FROM notification", Int::class.java))
            tasks.forEach(Runnable::run)
            tasks.forEach(Runnable::run)
            assertEquals(listOf("LEAGUE_RESULT", "NOTICE", "RUNNING_REMINDER"), jdbc.queryForList("""
                SELECT n.type FROM notification_push p JOIN notification n ON n.id=p.notification_id
                ORDER BY n.type
            """.trimIndent(), String::class.java))
        }
    }

    @Test
    fun `rank event is handed off only on commit and a queue failure cannot roll back the source write`() {
        jdbc.update("INSERT INTO running_record (user_id, distance) VALUES (7, 1000)")
        val tasks = mutableListOf<Runnable>()
        pushEventContext(tasks).use { context ->
            transaction.executeWithoutResult { status ->
                jdbc.update("UPDATE running_record SET distance=2000 WHERE user_id=7")
                context.publishEvent(rankDrop(11))
                assertTrue(tasks.isEmpty())
                status.setRollbackOnly()
            }
            assertTrue(tasks.isEmpty())
            assertEquals(1000, jdbc.queryForObject("SELECT distance FROM running_record WHERE user_id=7", Int::class.java))

            transaction.executeWithoutResult {
                jdbc.update("UPDATE running_record SET distance=3000 WHERE user_id=7")
                context.publishEvent(rankDrop(99)) // Missing FK target makes queue registration fail.
                assertTrue(tasks.isEmpty())
            }
            tasks.single().run()
            assertEquals(3000, jdbc.queryForObject("SELECT distance FROM running_record WHERE user_id=7", Int::class.java))
            assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM notification", Int::class.java))
        }
    }

    @Test
    fun `concurrent rank events share one pending push and a new crossing is allowed after completion`() {
        jdbc.update("INSERT INTO league_participant (id) VALUES (11)")
        repository.saveConfiguration(7, NotificationConfiguration(pushEnabled = true, timezone = "Asia/Seoul"))
        repository.bindDevice(7, UUID.randomUUID().toString(), "ExpoPushToken[rank]", "IOS", repository.languageId("ko")!!)
        val registration = NotificationPushRegistrationService(queue, repository, NotificationService(repository) { })
        val barrier = CyclicBarrier(2)
        val executor = Executors.newFixedThreadPool(2)
        try {
            val events = listOf(rankDrop(11), rankDrop(11))
            executor.invokeAll(events.map { event -> Callable {
                barrier.await(10, TimeUnit.SECONDS)
                transaction.executeWithoutResult { registration.registerRankDrop(event) }
            } }, 15, TimeUnit.SECONDS).forEach { it.get() }

            val candidate = queue.candidates(Instant.now()).single()
            queue.claim(listOf(candidate), "rank-test", Instant.now())
            transaction.executeWithoutResult { registration.registerRankDrop(rankDrop(11)) }
            assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM notification", Int::class.java))

            val claimed = queue.claimed(listOf(candidate.id), "rank-test", Instant.now()).single()
            assertEquals(NotificationType.LEAGUE_RELEGATION_RISK, claimed.type)
            assertEquals(setOf(candidate.id), queue.beginDelivery(listOf(claimed), "rank-test", "rank-delivery"))
            queue.finish(listOf(PushOutcome(candidate.id, "rank-delivery", "RECEIPT_PENDING", Instant.now())))
            transaction.executeWithoutResult { registration.registerRankDrop(rankDrop(11)) }
            assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM notification_push", Int::class.java))

            jdbc.update("UPDATE notification_push SET status='PROVIDER_ACCEPTED' WHERE id=?", candidate.id)
            transaction.executeWithoutResult { registration.registerRankDrop(rankDrop(11)) }
            assertEquals(2, jdbc.queryForObject("SELECT COUNT(*) FROM notification_push", Int::class.java))
        } finally { executor.shutdownNow() }
    }

    private fun rankDrop(participantId: Long) = LeagueRankDropped(UUID.randomUUID(), 7, participantId, LeagueRankDropKind.RELEGATION_RISK)

    private fun pushEventContext(tasks: MutableList<Runnable>) = AnnotationConfigApplicationContext().apply {
        registerBean(PlatformTransactionManager::class.java, Supplier { transaction.transactionManager!! })
        registerBean(NotificationRepository::class.java, Supplier { repository })
        registerBean(NotificationPushRepository::class.java, Supplier { queue })
        registerBean("taskScheduler", TaskExecutor::class.java, Supplier { TaskExecutor { tasks += it } })
        register(PushEventTransactions::class.java, NotificationService::class.java,
            NotificationPushRegistrationService::class.java, NotificationPushListener::class.java)
        refresh()
    }

    private fun insertQueueFixture(id: Long, device: DeviceBinding, now: Instant) {
        jdbc.update("""INSERT INTO notification_push (notification_id, user_device_id, binding_version, next_attempt_datetime)
            VALUES (?,?,?,?)""", id, device.id, device.version, NotificationRepository.utc(now))
    }

    private fun devices(userId: Long): List<DeviceBinding> = jdbc.query(
        "SELECT id, binding_version FROM user_device WHERE user_id=? AND is_enabled=1 AND push_token IS NOT NULL",
        { rs, _ -> DeviceBinding(rs.getLong(1), rs.getLong(2)) }, userId
    )

    @EnableTransactionManagement
    class PushEventTransactions

    @Test
    fun `language backfill preserves system and no reminder is created for a non runner`() {
        assertEquals(repository.languageId("ja"), jdbc.queryForObject("SELECT language_id FROM user_configuration WHERE user_id=7", Int::class.java))
        assertNull(jdbc.queryForObject("SELECT language_id FROM user_configuration WHERE user_id=9", Int::class.java))
        assertTrue(repository.dueReminders(Instant.now()).isEmpty())
    }

    @Test
    fun `old or duplicate Health records cannot rewind the anchor or repeat completed reminders`() {
        repository.recordCompletion(7, anchor)
        val first = repository.dueReminders(anchor.plusSeconds(48 * 3600)).single()
        assertTrue(repository.advanceReminder(first, anchor.plusSeconds(72 * 3600)))
        repository.recordCompletion(7, anchor)
        repository.recordCompletion(7, anchor.minusSeconds(60))
        assertTrue(repository.dueReminders(first.next).isEmpty())
        val second = repository.dueReminders(anchor.plusSeconds(72 * 3600)).single()
        assertTrue(repository.advanceReminder(second, null))
        assertTrue(repository.dueReminders(anchor.plusSeconds(90 * 86400)).isEmpty())
        val newRun = anchor.plusSeconds(80 * 3600)
        repository.recordCompletion(7, newRun)
        assertEquals(newRun, repository.reminderAnchor(7))
        assertEquals(newRun.plusSeconds(48 * 3600), repository.dueReminders(newRun.plusSeconds(48 * 3600)).single().next)
    }

    @Test
    fun `first state after rollout includes a newer existing completed run`() {
        val latest = anchor.plusSeconds(3600)
        jdbc.update("INSERT INTO running_record (user_id, end_datetime, is_end, is_statistic_included) VALUES (7, ?, 1, 1)", NotificationRepository.utc(latest))
        repository.recordCompletion(7, anchor)
        assertEquals(latest, repository.reminderAnchor(7))
    }

    @Test
    fun `a night reminder waits in the queue until morning and then keeps both rounds`() {
        repository.saveConfiguration(7, NotificationConfiguration(timezone = "Asia/Seoul"))
        val run = Instant.parse("2026-10-10T15:00:00Z")
        repository.recordCompletion(7, run)
        val service = NotificationService(repository) { }
        val night = run.plusSeconds(48 * 3600)
        val morning = Instant.parse("2026-10-13T00:00:00Z")
        assertFalse(service.generateReminder(repository.dueReminders(night).single(), night))
        assertTrue(repository.dueReminders(morning.minusSeconds(1)).isEmpty())
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM notification", Int::class.java))

        assertTrue(service.generateReminder(repository.dueReminders(morning).single(), morning))
        assertEquals(run.plusSeconds(72 * 3600), repository.dueReminders(run.plusSeconds(72 * 3600)).single().next)
        assertEquals("RUNNING_REMINDER:${run.epochSecond}:48",
            jdbc.queryForObject("SELECT source_key FROM notification", String::class.java))
    }

    @Test
    fun `two transactions generate one reminder and an inbox failure rolls back the advance`() {
        repository.recordCompletion(7, anchor)
        val first = repository.dueReminders(anchor.plusSeconds(48 * 3600)).single()
        val next = anchor.plusSeconds(72 * 3600)
        assertFailsWith<IllegalStateException> {
            transaction.execute {
                assertTrue(repository.advanceReminder(first, next))
                error("Simulated inbox failure")
            }
        }
        assertEquals(first, repository.dueReminders(first.next).single())
        val barrier = CyclicBarrier(2)
        val executor = Executors.newFixedThreadPool(2)
        try {
            val results = executor.invokeAll(List(2) { Callable {
                barrier.await()
                transaction.execute { NotificationService(repository) { }.generateReminder(first, first.next) }
            } }).map { it.get() }
            assertEquals(1, results.count { it == true })
            assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM notification", Int::class.java))
            assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM notification_push", Int::class.java))
        } finally { executor.shutdownNow() }
    }

    @Test
    fun `reminder delivery rejects a changed timezone without spending a send attempt`() {
        val now = Instant.now().truncatedTo(ChronoUnit.SECONDS)
        repository.recordCompletion(7, now.minus(48, ChronoUnit.HOURS))
        repository.saveConfiguration(7, NotificationConfiguration(pushEnabled = true, timezone = "UTC"))
        val id = repository.createNotification(7, NotificationType.RUNNING_REMINDER, "test", null, null, now)
        val device = repository.bindDevice(7, UUID.randomUUID().toString(), "ExpoPushToken[test]", "IOS", repository.languageId("ko")!!)
        insertQueueFixture(id, device, now)
        val candidates = queue.candidates(now)
        queue.claim(candidates, "claimed", now)
        val jobs = queue.claimed(candidates.map { it.id }, "claimed", now)
        assertEquals("UTC", jobs.single().configuration.timezone)
        repository.updateTimezone(7, "Asia/Seoul")
        assertTrue(queue.beginDelivery(jobs, "claimed", "delivery").isEmpty())
        assertEquals(0, jdbc.queryForObject("SELECT attempt_count FROM notification_push", Int::class.java))
        val current = queue.claimed(candidates.map { it.id }, "claimed", now)
        assertEquals(setOf(current.single().id), queue.beginDelivery(current, "claimed", "delivery"))
        val morning = now.plus(10, ChronoUnit.HOURS)
        val deferred = PushOutcome(current.single().id, "delivery", "PENDING", morning, releaseAttempt = true)
        queue.finish(listOf(deferred.copy(lease = "claimed")))
        assertEquals(1, jdbc.queryForObject("SELECT attempt_count FROM notification_push", Int::class.java))
        queue.finish(listOf(deferred))
        assertEquals(0, jdbc.queryForObject("SELECT attempt_count FROM notification_push", Int::class.java))
        assertTrue(queue.candidates(morning.minusSeconds(1)).isEmpty())
        assertEquals(candidates, queue.candidates(morning))
    }

    @Test
    fun `queue CAS chooses one sender and an expired worker cannot overwrite its replacement`() {
        val now = Instant.now().minusSeconds(120)
        val id = repository.createNotification(7, NotificationType.RUNNING_REMINDER, "test", null, null, now)
        val device = repository.bindDevice(7, UUID.randomUUID().toString(), "ExpoPushToken[test]", "IOS", repository.languageId("ko")!!)
        insertQueueFixture(id, device, now)
        val candidate = queue.candidates(now).single()
        queue.claim(listOf(candidate), "first", now)
        queue.claim(listOf(candidate), "other", now)
        assertEquals("first", jdbc.queryForObject("SELECT lease_token FROM notification_push WHERE id = ?", String::class.java, candidate.id))
        queue.recoverExpired()
        assertTrue(queue.candidates(Instant.now()).isEmpty())
        assertEquals(1, queue.claimed(listOf(candidate.id), "first", Instant.now().plusSeconds(120)).size)
        jdbc.update("UPDATE notification_push SET locked_until_datetime = UTC_TIMESTAMP() WHERE id = ?", candidate.id)
        queue.recoverExpired()
        val replacement = queue.candidates(Instant.now()).single()
        queue.claim(listOf(replacement), "replacement", Instant.now())
        queue.finish(listOf(PushOutcome(candidate.id, "first", "FAILED", Instant.now(), "DeviceNotRegistered")))
        assertEquals("SENDING", jdbc.queryForObject("SELECT status FROM notification_push WHERE id = ?", String::class.java, candidate.id))
        assertEquals(listOf(device), devices(7))
        queue.finish(listOf(PushOutcome(candidate.id, "replacement", "FAILED", Instant.now(), "DeviceNotRegistered")))
        assertEquals("FAILED", jdbc.queryForObject("SELECT status FROM notification_push WHERE id = ?", String::class.java, candidate.id))
        assertTrue(devices(7).isEmpty())
    }

    @Test
    fun `binding version prevents stale logout and stale provider errors from disabling another account`() {
        val installation = UUID.randomUUID().toString()
        val first = repository.bindDevice(7, installation, "ExpoPushToken[test]", "IOS", repository.languageId("ja")!!)
        val now = Instant.now()
        val id = repository.createNotification(7, NotificationType.RUNNING_REMINDER, "test", null, null, now)
        insertQueueFixture(id, first, now)
        val candidate = queue.candidates(now).single()
        queue.claim(listOf(candidate), "previous-owner", now)
        val second = repository.bindDevice(9, installation, "ExpoPushToken[test]", "IOS", repository.languageId("ko")!!)
        assertTrue(second.version > first.version)
        repository.unbindDevice(7, installation, first.version)
        queue.finish(listOf(PushOutcome(candidate.id, "previous-owner", "FAILED", now, "DeviceNotRegistered")))
        assertEquals("ExpoPushToken[test]", jdbc.queryForObject(
            "SELECT push_token FROM user_device WHERE id = ?", String::class.java, second.id))
        assertEquals(listOf(second), devices(9))
    }

    @Test
    fun `withdrawal detaches every device for that user only`() {
        val languageId = repository.languageId("ko")!!
        repository.bindDevice(7, UUID.randomUUID().toString(), "ExpoPushToken[first]", "IOS", languageId)
        repository.bindDevice(7, UUID.randomUUID().toString(), "ExpoPushToken[second]", "ANDROID", languageId)
        repository.bindDevice(9, UUID.randomUUID().toString(), "ExpoPushToken[other]", "IOS", languageId)
        repository.detachAllDevices(7)
        assertTrue(devices(7).isEmpty())
        assertEquals(1, devices(9).size)
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM user_device WHERE push_token IS NOT NULL", Int::class.java))
    }

    @Test
    fun `notice publication is idempotent and inbox detail is isolated per user`() {
        val service = NotificationService(repository) { }
        val notice = transaction.execute { service.createNotice(8, listOf(
            NotificationText("ko", "공지", "본문"), NotificationText("ja", "お知らせ", "本文"))) }!!
        transaction.execute { service.publishNotice(8, notice) }
        transaction.execute { service.publishNotice(8, notice) }
        assertEquals(3, jdbc.queryForObject("SELECT COUNT(*) FROM notification", Int::class.java))
        val item = service.inbox(7, "ja", null, 20).single()
        assertEquals("お知らせ", item.title)
        assertFailsWith<com.example.running.exception.ApiException> { service.open(9, item.id, "ko") }
        assertNull(repository.inbox(7, "ko", null, 20, Instant.now()).single().readDatetime)
        assertNotNull(service.open(7, item.id, "ja").readDatetime)
    }

    @Test
    fun `publication spans pages once and two expiry passes leave unexpired notifications alone`() {
        jdbc.batchUpdate("INSERT INTO user (id) VALUES (?)", (10L..507L).map { arrayOf<Any>(it) })
        val deliveries = mutableListOf<Long>()
        val service = NotificationService(repository) { deliveries.addAll((it as NotificationsReadyForPush).notificationIds) }
        val notice = transaction.execute { service.createNotice(8, listOf(
            NotificationText("ko", "공지", "본문"), NotificationText("ja", "お知らせ", "本文"))) }!!
        transaction.executeWithoutResult { service.publishNotice(8, notice) }
        transaction.executeWithoutResult { service.publishNotice(8, notice) }
        assertEquals(501, deliveries.size)
        assertEquals(501, deliveries.distinct().size)
        assertEquals((7L..507L).toList(), jdbc.queryForList(
            "SELECT user_id FROM notification WHERE notice_id = ? ORDER BY user_id", Long::class.java, notice))

        val future = Instant.now().plus(91, ChronoUnit.DAYS)
        val keep = repository.createNotification(7, NotificationType.RUNNING_REMINDER, "future", null, null, future)
        transaction.executeWithoutResult { service.purgeExpired(future) }
        assertEquals(1, repository.expiredIds(future).size)
        transaction.executeWithoutResult { service.purgeExpired(future) }
        assertEquals(listOf(keep), jdbc.queryForList("SELECT id FROM notification", Long::class.java))
    }

    @Test
    fun `concurrent partial configuration changes preserve both device choices`() {
        val service = NotificationService(repository) { }
        repository.saveConfiguration(7, NotificationConfiguration(pushEnabled = true, timezone = "Asia/Seoul"))
        val barrier = CyclicBarrier(2)
        val executor = Executors.newFixedThreadPool(2)
        try {
            val league = executor.submit(Callable {
                barrier.await()
                transaction.execute { service.patchConfiguration(7, NotificationConfigurationPatch(leaguePushEnabled = false)) }
            })
            val reminder = executor.submit(Callable {
                barrier.await()
                transaction.execute { service.patchConfiguration(7, NotificationConfigurationPatch(reminderPushEnabled = false)) }
            })
            assertFalse(league.get()!!.leaguePushEnabled)
            assertFalse(reminder.get()!!.reminderPushEnabled)
            assertEquals(NotificationConfiguration(pushEnabled = true, leaguePushEnabled = false,
                reminderPushEnabled = false, timezone = "Asia/Seoul"), repository.configuration(7))
        } finally { executor.shutdownNow() }
    }

    @Test
    fun `a concurrent preference patch and timezone sync preserve both changes`() {
        val service = NotificationService(repository) { }
        repository.saveConfiguration(7, NotificationConfiguration(pushEnabled = true, timezone = "Asia/Seoul"))
        val barrier = CyclicBarrier(2)
        val executor = Executors.newFixedThreadPool(2)
        try {
            val preference = executor.submit(Callable {
                barrier.await()
                transaction.execute { service.patchConfiguration(7, NotificationConfigurationPatch(leaguePushEnabled = false)) }
            })
            val timezone = executor.submit(Callable {
                barrier.await()
                transaction.execute { service.updateTimezone(7, "Asia/Tokyo") }
            })
            assertFalse(preference.get()!!.leaguePushEnabled)
            timezone.get()
            assertEquals(NotificationConfiguration(pushEnabled = true, leaguePushEnabled = false,
                timezone = "Asia/Tokyo"), repository.configuration(7))
        } finally { executor.shutdownNow() }
    }

    @Test
    fun `partial opt in without a timezone rolls back the inserted configuration`() {
        val service = NotificationService(repository) { }
        assertFailsWith<com.example.running.exception.ApiException> {
            transaction.execute { service.patchConfiguration(9, NotificationConfigurationPatch(pushEnabled = true)) }
        }
        assertEquals(NotificationConfiguration(), repository.configuration(9))
        val saved = transaction.execute {
            service.patchConfiguration(9, NotificationConfigurationPatch(pushEnabled = true, timezone = "Asia/Tokyo"))
        }
        assertEquals(NotificationConfiguration(pushEnabled = true, timezone = "Asia/Tokyo"), saved)
    }

    @Test
    fun `retrying a rate limited receipt clears its ticket and counts only the next actual send`() {
        val now = Instant.now().truncatedTo(ChronoUnit.SECONDS)
        repository.saveConfiguration(7, NotificationConfiguration(pushEnabled = true, timezone = "Asia/Seoul"))
        val id = repository.createNotification(7, NotificationType.NOTICE, "receipt-rate", null, null, now)
        val device = repository.bindDevice(7, UUID.randomUUID().toString(), "ExpoPushToken[receipt-rate]", "IOS", repository.languageId("ko")!!)
        insertQueueFixture(id, device, now)
        val candidate = queue.candidates(now).single()
        queue.claim(listOf(candidate), "send", now)
        val first = queue.claimed(listOf(candidate.id), "send", now).single()
        assertEquals(setOf(candidate.id), queue.beginDelivery(listOf(first), "send", "sent"))
        queue.finish(listOf(PushOutcome(candidate.id, "sent", "RECEIPT_PENDING", now, ticket = "ticket", ticketCreated = now)))

        queue.claim(queue.candidates(now), "receipt", now)
        val receipt = queue.claimed(listOf(candidate.id), "receipt", now).single()
        assertEquals(now, receipt.ticketCreated)
        assertEquals(1, receipt.attemptCount)
        assertEquals(setOf(candidate.id), queue.beginDelivery(listOf(receipt), "receipt", "polled"))
        queue.finish(listOf(PushOutcome(candidate.id, "polled", "PENDING", now,
            error = "MessageRateExceeded", clearTicket = true)))

        queue.claim(queue.candidates(now), "retry", now)
        val retry = queue.claimed(listOf(candidate.id), "retry", now).single()
        assertNull(retry.ticketId)
        assertNull(retry.ticketCreated)
        assertEquals(1, retry.attemptCount)
        assertEquals(setOf(candidate.id), queue.beginDelivery(listOf(retry), "retry", "retried"))
        assertEquals(2, jdbc.queryForObject("SELECT attempt_count FROM notification_push WHERE id = ?", Int::class.java, candidate.id))
        val retriedAt = now.plusSeconds(5)
        queue.finish(listOf(PushOutcome(candidate.id, "retried", "RECEIPT_PENDING", retriedAt,
            ticket = "replacement-ticket", ticketCreated = retriedAt)))
        assertEquals(NotificationRepository.utc(retriedAt), jdbc.queryForObject(
            "SELECT ticket_created_datetime FROM notification_push WHERE id = ?", java.time.LocalDateTime::class.java, candidate.id))
    }

    @Test
    fun `legacy ticket receives one grace window that polling and recovery cannot extend`() {
        val now = Instant.now().truncatedTo(ChronoUnit.SECONDS)
        jdbc.execute(Files.readString(Path.of("deploy/rollback-notification-ticket-time.sql")))
        val id = repository.createNotification(7, NotificationType.NOTICE, "legacy-ticket", null, null, now.minusSeconds(7 * 86400))
        val device = repository.bindDevice(7, UUID.randomUUID().toString(), "ExpoPushToken[legacy-ticket]", "IOS", repository.languageId("ko")!!)
        insertQueueFixture(id, device, now)
        jdbc.update("""UPDATE notification_push SET provider_ticket_id = 'legacy', status = 'RECEIPT_PENDING',
            attempt_count = 1, created_datetime = ? WHERE notification_id = ?""", NotificationRepository.utc(now.minusSeconds(7 * 86400)), id)
        jdbc.execute(Files.readString(Path.of("src/main/resources/db/migration/V1.11.0__add_notification_ticket_created_datetime.sql")))
        val candidate = queue.candidates(now).single()
        assertEquals("legacy", jdbc.queryForObject("SELECT provider_ticket_id FROM notification_push WHERE id = ?", String::class.java, candidate.id))
        assertNull(jdbc.queryForObject("SELECT ticket_created_datetime FROM notification_push WHERE id = ?", java.time.LocalDateTime::class.java, candidate.id))

        queue.claim(listOf(candidate), "first", now)
        assertEquals(now, queue.claimed(listOf(candidate.id), "first", now).single().ticketCreated)
        queue.claim(listOf(candidate), "loser", now.plusSeconds(5))
        assertTrue(queue.claimed(listOf(candidate.id), "loser", now.plusSeconds(5)).isEmpty())
        queue.finish(listOf(PushOutcome(candidate.id, "first", "RECEIPT_PENDING", now.plusSeconds(900))))

        val later = now.plusSeconds(900)
        queue.claim(queue.candidates(later), "poll", later)
        assertEquals(now, queue.claimed(listOf(candidate.id), "poll", later).single().ticketCreated)
        val recoveredAt = later.plusSeconds(61)
        jdbc.update("UPDATE notification_push SET locked_until_datetime = UTC_TIMESTAMP() WHERE id = ?", candidate.id)
        queue.recoverExpired()
        queue.claim(queue.candidates(recoveredAt), "recovered", recoveredAt)
        assertEquals(now, queue.claimed(listOf(candidate.id), "recovered", recoveredAt).single().ticketCreated)
    }

    @Test
    fun `rollback removes only new schema and preserves legacy language`() {
        val sql = Files.readString(Path.of("deploy/rollback-notifications.sql"))
            .lineSequence().filterNot { it.trimStart().startsWith("--") }.joinToString("\n")
        sql.split(';').filter { it.isNotBlank() }.forEach(jdbc::execute)
        assertEquals("ja", jdbc.queryForObject("SELECT language FROM user_configuration WHERE user_id=7", String::class.java))
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM information_schema.tables WHERE table_schema=? AND table_name='notification'", Int::class.java, database))
    }
}

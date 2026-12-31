package com.example.running.domain.follow.service

import com.example.running.domain.league.service.BotAvatarService
import com.example.running.domain.activitylog.service.ActivityLogRetentionService
import com.example.running.domain.auth.entity.OAuthToken
import com.example.running.domain.auth.service.AppleTokenRevokeService
import com.example.running.domain.auth.service.OAuthTokenService
import com.example.running.domain.avatar.entity.Avatar
import com.example.running.domain.avatar.service.AvatarEquipmentDatabaseTest
import com.example.running.domain.follow.repository.FollowRepository
import com.example.running.domain.garmin.service.GarminConnectionService
import com.example.running.domain.league.repository.LeagueSessionRepository
import com.example.running.domain.league.service.LeagueParticipantService
import com.example.running.domain.league.service.LeagueRankChangeService
import com.example.running.domain.league.service.LeagueSessionService
import com.example.running.domain.notification.service.NotificationService
import com.example.running.domain.running.entity.RunningRecord
import com.example.running.domain.running.enums.RunningAcceptanceStatus
import com.example.running.domain.running.enums.RunningAcceptanceStatus.ACCEPTED
import com.example.running.domain.running.enums.RunningAcceptanceStatus.DUPLICATE
import com.example.running.domain.running.enums.RunningAcceptanceStatus.PERSONAL_ONLY
import com.example.running.domain.running.enums.RunningRecordSource
import com.example.running.domain.running.enums.RunningRecordSource.*
import com.example.running.domain.running.repository.RunningRecordRepository
import com.example.running.domain.user.entity.User
import com.example.running.domain.user.repository.UserRepository
import com.example.running.domain.user.service.UserAccountService
import com.example.running.domain.user.service.UserService
import com.example.running.domain.payment.service.PaymentAccountService
import com.example.running.exception.ApiError
import com.example.running.exception.ApiException
import jakarta.persistence.EntityManager
import jakarta.persistence.PersistenceContext
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable
import org.mockito.Mockito.doAnswer
import org.mockito.Mockito.mock
import org.mockito.Mockito.spy
import org.mockito.Mockito.`when`
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.context.annotation.Import
import org.springframework.data.jpa.repository.config.EnableJpaRepositories
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig
import org.springframework.transaction.support.TransactionTemplate
import java.time.LocalDate
import java.time.OffsetDateTime
import java.util.Locale
import java.util.concurrent.Callable
import java.util.concurrent.CountDownLatch
import java.util.concurrent.CyclicBarrier
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit.SECONDS
import kotlin.test.*

@EnabledIfEnvironmentVariable(named = "AVATAR_EQUIPMENT_TEST_DB_URL", matches = "jdbc:mariadb://127[.]0[.]0[.]1:[0-9]+/test_avatar")
@SpringJUnitConfig(FollowDatabaseTest.Config::class)
class FollowDatabaseTest @Autowired constructor(
    private val follow: FollowService,
    private val relationships: FollowRepository,
    private val users: UserService,
    private val tokens: OAuthTokenService,
    private val jdbc: JdbcTemplate,
    private val tx: TransactionTemplate,
) {
    @Configuration
    @EnableJpaRepositories(basePackageClasses = [LeagueSessionRepository::class, UserRepository::class,
        RunningRecordRepository::class])
    @Import(AvatarEquipmentDatabaseTest.Config::class, FollowService::class, LeagueParticipantService::class,
        UserService::class, BotAvatarService::class)
    class Config {
        @Bean fun sessions(repo: LeagueSessionRepository): LeagueSessionService = FixedSeasonService(repo)

        @Bean fun relationships(jdbc: NamedParameterJdbcTemplate) = spy(FollowRepository(jdbc))
        @Bean fun rankChanges() = mock(LeagueRankChangeService::class.java)
        @Bean fun userAccounts() = mock(UserAccountService::class.java)
        @Bean fun paymentAccounts() = mock(PaymentAccountService::class.java)
        @Bean fun tokens() = mock(OAuthTokenService::class.java)
        @Bean fun apple() = mock(AppleTokenRevokeService::class.java)
        @Bean fun notifications() = mock(NotificationService::class.java)
        @Bean fun garmin() = mock(GarminConnectionService::class.java)
        @Bean fun activityLog() = mock(ActivityLogRetentionService::class.java)
    }

    open class FixedSeasonService(repo: LeagueSessionRepository) : LeagueSessionService(repo) {
        override fun calculateSeasonPeriod(reference: OffsetDateTime) = super.calculateSeasonPeriod(MONDAY_START)
    }

    @PersistenceContext private lateinit var em: EntityManager
    private val ids = mutableListOf<Long>()

    @Test
    fun `an issued code does not make a disabled profile readable`() {
        val owner = runner("Disabled profile")
        follow.getMe(owner)
        jdbc.update("UPDATE user SET is_enabled = FALSE WHERE id = ?", owner)
        assertEquals(ApiError.NOT_FOUND_USER.status, assertFailsWith<ApiException> { follow.getMe(owner) }.status)
    }

    @Test
    fun `parallel first reads give the same private code and lookups normalize its exact spelling`() {
        val owner = runner("Code owner")
        val viewer = runner("Viewer")
        tx.executeWithoutResult {
            em.persist(Avatar(0, em.getReference(User::class.java, owner), true, 0, "#556677"))
        }

        val results = race({ follow.getMe(owner) }, { follow.getMe(owner) })
        val code = results.first.code
        assertTrue(Regex("[0-9a-z]{10}").matches(code))
        assertEquals(results.first, results.second)
        assertFalse(results.first.sharing)
        assertNotEquals(code, follow.getMe(viewer).code)

        val found = follow.lookup(viewer, " " + code.uppercase(Locale.ROOT).chunked(5).joinToString(" ") + "\t")
        assertEquals(owner, found.id)
        assertEquals("Code owner", found.nickname)
        assertEquals("#556677", found.avatar?.hairColor)
        assertFalse(found.following)
        assertEquals("CANNOT_FOLLOW_SELF", assertFailsWith<ApiException> { follow.lookup(owner, code) }.code)
        assertEquals("FRIEND_CODE_NOT_FOUND",
            assertFailsWith<ApiException> { follow.lookup(viewer, "0".repeat(10).takeUnless { it == code } ?: "1".repeat(10)) }.code)
        assertEquals("INVALID_FRIEND_CODE", assertFailsWith<ApiException> { follow.lookup(viewer, code.dropLast(1)) }.code)
        assertEquals("INVALID_FRIEND_CODE", assertFailsWith<ApiException> { follow.lookup(viewer, "K" + code.drop(1)) }.code)
    }

    @Test
    fun `duplicate follow and delete preserve direction and reciprocal edges are independent`() {
        val owner = runner("Owner")
        val target = runner("Target")
        val ownerCode = follow.getMe(owner).code
        val targetCode = follow.getMe(target).code

        race({ follow.follow(owner, targetCode) }, { follow.follow(owner, targetCode) })
        assertEquals(listOf(target), follow.following(owner).map { it.id })
        assertEquals(listOf(owner), follow.followers(target).map { it.id })
        assertTrue(follow.lookup(owner, targetCode).following)
        assertEquals(1, follow.getMe(owner).followingCount)
        assertEquals(0, follow.getMe(owner).followerCount)
        assertTrue(follow.following(target).isEmpty())

        race({ follow.follow(owner, targetCode) }, { follow.follow(target, ownerCode) })
        follow.unfollow(owner, target)
        follow.unfollow(owner, target)
        assertTrue(follow.following(owner).isEmpty())
        assertEquals(listOf(target), follow.followers(owner).map { it.id })
        assertEquals(listOf(owner), follow.following(target).map { it.id })
    }

    @Test
    fun `each recipient has an independent invitation and accepting a retry never restores an unfollow`() {
        val inviter = runner("Inviter")
        val guest = runner("Guest")
        val other = runner("Other")
        val code = follow.getMe(inviter).code
        val token = follow.issueInvitation(inviter).token
        assertTrue(token.matches(Regex("[a-f0-9]{32}")))
        assertNotEquals(token, follow.issueInvitation(inviter).token)
        assertNull(follow.inviter(code))
        assertEquals("INVITATION_UNAVAILABLE", assertFailsWith<ApiException> { follow.openInvitation(guest, code) }.code)
        assertEquals("INVALID_FRIEND_CODE", assertFailsWith<ApiException> { follow.follow(guest, token) }.code)
        assertEquals("CANNOT_FOLLOW_SELF", assertFailsWith<ApiException> { follow.openInvitation(inviter, token) }.code)
        assertEquals("Inviter", follow.inviter(token))
        assertTrue(follow.pendingInvitations(guest).isEmpty())

        val (first, duplicate) = race({ follow.openInvitation(guest, token) }, { follow.openInvitation(guest, token) })
        assertEquals(first, duplicate)
        assertEquals(listOf(first), follow.pendingInvitations(guest))
        val second = follow.openInvitation(other, token)
        assertEquals("INVITATION_UNAVAILABLE", assertFailsWith<ApiException> { follow.acceptInvitation(other, first.id) }.code)
        assertFailsWith<ApiException> { follow.dismissInvitation(other, first.id) }
        assertTrue(follow.following(inviter).isEmpty())
        follow.follow(inviter, follow.getMe(guest).code)
        race({ follow.acceptInvitation(guest, first.id) }, { follow.acceptInvitation(guest, first.id) })
        follow.dismissInvitation(guest, first.id)
        assertTrue(follow.pendingInvitations(guest).isEmpty())
        assertEquals(listOf(second), follow.pendingInvitations(other))
        assertEquals(listOf(inviter), follow.following(guest).map { it.id })
        assertEquals(listOf(inviter), follow.followers(guest).map { it.id })
        follow.unfollow(inviter, guest)
        follow.acceptInvitation(guest, first.id)
        assertTrue(follow.followers(guest).isEmpty())
        assertFailsWith<ApiException> { follow.openInvitation(guest, token) }

        follow.dismissInvitation(other, second.id)
        assertTrue(follow.pendingInvitations(other).isEmpty())
        assertFailsWith<ApiException> { follow.acceptInvitation(other, second.id) }
        assertEquals(second, follow.openInvitation(other, token))
        users.withdraw(guest)
        assertEquals(listOf(second), follow.pendingInvitations(other))
        users.withdraw(inviter)
        assertNull(follow.inviter(token))
        assertTrue(follow.pendingInvitations(other).isEmpty())
        assertFailsWith<ApiException> { follow.acceptInvitation(other, second.id) }
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM user_invitation WHERE invitee_id IN (?, ?)",
            Int::class.java, guest, other))
    }

    @Test
    fun `a failed receipt update rolls back both follow edges and leaves the invitation pending`() {
        val owner = runner("Owner")
        val guest = runner("Guest")
        val receipt = follow.openInvitation(guest, follow.issueInvitation(owner).token)
        doAnswer { throw IllegalStateException("Receipt write failed") }
            .`when`(relationships).finishInvitation(guest, receipt.id, "ACCEPTED")

        assertFailsWith<IllegalStateException> { follow.acceptInvitation(guest, receipt.id) }
        assertTrue(follow.following(guest).isEmpty())
        assertTrue(follow.following(owner).isEmpty())
        assertEquals(listOf(receipt), follow.pendingInvitations(guest))
    }

    @Test
    fun `disabled and expired links no longer appear in previews pending lists or accepts`() {
        val owner = runner("Owner")
        val guest = runner("Guest")
        for (change in listOf("status = 'DISABLED'", "expired_datetime = CURRENT_TIMESTAMP")) {
            val token = follow.issueInvitation(owner).token
            val receipt = follow.openInvitation(guest, token)
            jdbc.update("UPDATE user_invitation SET $change WHERE inviter_id = ?", owner)
            assertNull(follow.inviter(token))
            assertTrue(follow.pendingInvitations(guest).isEmpty())
            assertFailsWith<ApiException> { follow.acceptInvitation(guest, receipt.id) }
            assertFailsWith<ApiException> { follow.openInvitation(guest, token) }
        }
        assertTrue(follow.followers(guest).isEmpty())
    }

    @Test
    fun `followers can compare the whole KST week only while each followed runner opts in`() {
        val viewer = runner("Viewer")
        val leader = runner("Leader")
        val third = runner("Third")
        val zero = runner("Zero")
        val privateRunner = runner("Private")
        val inbound = runner("Inbound")
        val outside = runner("Outside")
        val viewerCode = follow.getMe(viewer).code
        follow.follow(viewer, follow.getMe(leader).code)
        follow.follow(viewer, follow.getMe(third).code)
        follow.follow(viewer, follow.getMe(zero).code)
        follow.follow(viewer, follow.getMe(privateRunner).code)
        follow.follow(inbound, viewerCode)
        follow.setSharing(zero, true)
        follow.setSharing(privateRunner, true)
        follow.setSharing(privateRunner, false)
        follow.setSharing(inbound, true)
        follow.setSharing(outside, true)

        run(viewer, 1500, MONDAY_START, LIVE)
        run(leader, 100, MONDAY_START, LIVE, storedEnd = MONDAY_START.minusSeconds(1))
        run(leader, 200, MONDAY_START.plusDays(1), HEALTH)
        run(leader, 300, MONDAY_START.plusDays(2), GARMIN)
        run(leader, 400, MONDAY_START.plusDays(3), APPLE_WATCH)
        run(leader, 500, SUNDAY_END, WEAR_OS)
        run(leader, 9000, MONDAY_START.minusSeconds(1))
        run(leader, 9000, SUNDAY_END.plusSeconds(1))
        run(leader, 8000, MONDAY_START.plusDays(2), status = PERSONAL_ONLY)
        run(leader, 8000, MONDAY_START.plusDays(2), status = DUPLICATE, included = false)
        run(leader, 8000, MONDAY_START.plusDays(2), included = false)
        run(leader, 8000, MONDAY_START.plusDays(2), ended = false)
        run(third, 1200, MONDAY_START)
        run(zero, 0, MONDAY_START)
        run(privateRunner, 10000, MONDAY_START)
        run(inbound, 10000, MONDAY_START)
        run(outside, 10000, MONDAY_START)

        assertEquals(listOf(viewer), follow.ranking(viewer).entries.map { it.id })
        follow.setSharing(leader, true)
        follow.setSharing(third, true)
        val published = follow.ranking(viewer)
        assertEquals(LocalDate.parse("2026-12-14"), published.startDate)
        assertEquals(LocalDate.parse("2026-12-20"), published.endDate)
        assertEquals(4, published.followingCount)
        assertEquals(listOf(viewer, leader, third), published.entries.map { it.id })
        assertEquals(listOf(1500L, 1500L, 1200L), published.entries.map { it.distance })
        assertEquals(listOf(1, 1, 3), published.entries.map { it.rank })
        assertEquals(listOf(true, false, false), published.entries.map { it.me })

        follow.setSharing(leader, false)
        assertEquals(listOf(viewer, third), follow.ranking(viewer).entries.map { it.id })
        assertEquals(listOf(leader), follow.ranking(leader).entries.map { it.id })
    }

    @Test
    fun `withdrawal removes both directions and cannot be undone by a competing follow or sharing request`() {
        val watcher = runner("Watcher")
        val departing = runner("Departing")
        val newFollower = runner("New follower")
        val code = follow.getMe(departing).code
        follow.follow(watcher, code)
        follow.follow(departing, follow.getMe(watcher).code)
        follow.setSharing(departing, true)
        run(departing, 2500, MONDAY_START)
        assertEquals(listOf(departing), follow.ranking(watcher).entries.map { it.id })

        val locked = CountDownLatch(1)
        val lookedUp = CountDownLatch(1)
        val release = CountDownLatch(1)
        doAnswer { call ->
            call.callRealMethod().also { lookedUp.countDown() }
        }.`when`(relationships).lookup(newFollower, code)
        `when`(tokens.findAllByUserId(departing)).thenAnswer {
            locked.countDown()
            check(release.await(10, SECONDS))
            emptyList<OAuthToken>()
        }
        val executor = Executors.newFixedThreadPool(3)
        try {
            val withdrawal = executor.submit { users.withdraw(departing) }
            assertTrue(locked.await(10, SECONDS))
            val add = executor.submit(Callable { runCatching { follow.follow(newFollower, code) } })
            val share = executor.submit(Callable { runCatching { follow.setSharing(departing, true) } })
            assertTrue(lookedUp.await(10, SECONDS))
            release.countDown()
            withdrawal.get(15, SECONDS)
            assertEquals("FRIEND_CODE_NOT_FOUND", assertIs<ApiException>(add.get(15, SECONDS).exceptionOrNull()).code)
            val sharingResult = share.get(15, SECONDS)
            if (sharingResult.isFailure) assertIs<ApiException>(sharingResult.exceptionOrNull())
        } finally {
            release.countDown()
            executor.shutdownNow()
        }
        assertTrue(follow.ranking(watcher).entries.isEmpty())
        assertTrue(follow.following(watcher).isEmpty())
        assertTrue(follow.followers(watcher).isEmpty())
        assertEquals("FRIEND_CODE_NOT_FOUND", assertFailsWith<ApiException> { follow.lookup(watcher, code) }.code)
        assertEquals(0, jdbc.queryForObject(
            "SELECT COUNT(*) FROM user_follow WHERE follower_id = ? OR following_id = ?",
            Int::class.java, departing, departing))
        assertNull(jdbc.queryForObject("SELECT friend_code FROM user WHERE id = ?", String::class.java, departing))
        assertEquals(false, jdbc.queryForObject("SELECT share_distance FROM user_configuration WHERE user_id = ?",
            Boolean::class.javaObjectType, departing))
    }

    @Test
    fun `withdrawn requester gets the same account error regardless of the target code`() {
        val requester = runner("Requester")
        val target = runner("Target")
        val withdrawnCode = follow.getMe(requester).code
        val activeCode = follow.getMe(target).code
        users.withdraw(requester)

        val expected = assertFailsWith<ApiException> { follow.lookup(requester, activeCode) }
        for (code in listOf(withdrawnCode, activeCode)) {
            val actual = assertFailsWith<ApiException> { follow.follow(requester, code) }
            assertEquals(expected.status, actual.status)
            assertEquals(expected.message, actual.message)
            assertEquals(expected.code, actual.code)
        }
        assertTrue(follow.followers(target).isEmpty())
    }

    @Test
    fun `reciprocal followers can withdraw concurrently`() {
        val first = runner("First")
        val second = runner("Second")
        follow.follow(first, follow.getMe(second).code)
        follow.follow(second, follow.getMe(first).code)

        follow.openInvitation(first, follow.issueInvitation(second).token)
        follow.openInvitation(second, follow.issueInvitation(first).token)
        race({ users.withdraw(first) }, { users.withdraw(second) })

        assertEquals(0, jdbc.queryForObject(
            "SELECT COUNT(*) FROM user_follow WHERE follower_id IN (?, ?) OR following_id IN (?, ?)",
            Int::class.java, first, second, first, second))
        assertEquals(2, jdbc.queryForObject("SELECT COUNT(*) FROM user WHERE id IN (?, ?) AND is_deleted = TRUE",
            Int::class.java, first, second))
    }

    @AfterEach
    fun cleanup() {
        ids.forEach { jdbc.update("DELETE FROM user_invitation WHERE invitee_id = ?", it) }
        ids.forEach { jdbc.update("DELETE FROM user_invitation WHERE inviter_id = ?", it) }
        ids.forEach { id ->
            jdbc.update("DELETE FROM user_follow WHERE follower_id = ? OR following_id = ?", id, id)
            jdbc.update("DELETE FROM user_configuration WHERE user_id = ?", id)
            jdbc.update("DELETE FROM running_record WHERE user_id = ?", id)
            jdbc.update("DELETE FROM avatar WHERE user_id = ?", id)
            jdbc.update("DELETE FROM user WHERE id = ?", id)
        }
    }

    private fun runner(name: String): Long = checkNotNull(tx.execute {
        User(0).apply { updateProfile(name, null) }.also(em::persist).id
    }).also(ids::add)

    private fun run(
        user: Long,
        distance: Int,
        end: OffsetDateTime,
        source: RunningRecordSource = LIVE,
        status: RunningAcceptanceStatus = ACCEPTED,
        included: Boolean = true,
        ended: Boolean = true,
        storedEnd: OffsetDateTime = end
    ) {
        tx.executeWithoutResult {
            val stored = RunningRecord(user = em.getReference(User::class.java, user), distance = distance + 1,
                durationSec = 360, startDatetime = storedEnd.minusMinutes(6), endDatetime = storedEnd,
                source = source).apply {
                finishAcceptance(status, false)
                leagueDistanceOverride = distance
                leagueEndDatetimeOverride = end
                isStatisticIncluded = included
                isEnd = ended
            }
            em.persist(stored)
        }
    }

    private fun <T> race(first: () -> T, second: () -> T): Pair<T, T> {
        val executor = Executors.newFixedThreadPool(2)
        val ready = CyclicBarrier(2)
        return try {
            val futures = listOf(first, second).map { run ->
                executor.submit(Callable { ready.await(10, SECONDS); run() })
            }
            futures[0].get(15, SECONDS) to futures[1].get(15, SECONDS)
        } finally {
            executor.shutdownNow()
        }
    }

    private companion object {
        val MONDAY_START: OffsetDateTime = OffsetDateTime.parse("2026-12-13T15:00:00Z")
        val SUNDAY_END: OffsetDateTime = OffsetDateTime.parse("2026-12-20T14:59:59Z")
    }
}

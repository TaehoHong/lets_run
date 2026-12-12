package com.example.running.domain.garmin.repository

import com.example.running.domain.activity.repository.ActivityConnection
import com.example.running.domain.activity.repository.ActivityConnectionStatus
import com.example.running.domain.activity.repository.ActivityInbox
import com.example.running.domain.activity.repository.ActivityOAuthState
import com.example.running.domain.activity.repository.ActivityProviderRepository
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Repository
import java.time.Instant
import java.time.LocalDateTime

typealias GarminConnectionStatus = ActivityConnectionStatus
typealias GarminConnection = ActivityConnection
typealias GarminOAuthState = ActivityOAuthState
typealias GarminInbox = ActivityInbox

@Repository
class GarminRepository(private val jdbc: JdbcTemplate) {
    private val activityProviderRepository = ActivityProviderRepository(jdbc, "GARMIN")

    fun connection(userId: Long): GarminConnection? = activityProviderRepository.connection(userId)

    fun connectionByExternalId(id: String): GarminConnection? = activityProviderRepository.connectionByExternalId(id)

    fun connectionByGarminId(id: String): GarminConnection? = activityProviderRepository.connectionByExternalId(id)

    fun saveConnection(value: GarminConnection) = activityProviderRepository.saveConnection(value)

    fun setStatus(userId: Long, status: GarminConnectionStatus) = activityProviderRepository.setStatus(userId, status)

    fun clearConnection(userId: Long) = activityProviderRepository.clearConnection(userId)

    fun received(userId: Long, at: Instant) = activityProviderRepository.received(userId, at)

    fun imported(userId: Long, at: Instant, importedCount: Int) =
        activityProviderRepository.imported(userId, at, importedCount)

    fun dueConnections(now: Instant): List<Long> = activityProviderRepository.dueConnections(now)

    fun maintenanceAttempt(userId: Long, now: Instant) = activityProviderRepository.maintenanceAttempt(userId, now)

    fun insertState(state: GarminOAuthState) = activityProviderRepository.insertState(state)

    fun consumeState(hash: String, now: Instant): GarminOAuthState? = activityProviderRepository.consumeState(hash, now)

    fun state(hash: String): GarminOAuthState? = activityProviderRepository.state(hash)

    fun deleteStates(userId: Long) = activityProviderRepository.deleteStates(userId)

    fun enqueue(hash: String, payload: String, now: Instant) = activityProviderRepository.enqueue(hash, payload, now)

    fun nextInbox(now: Instant): GarminInbox? = activityProviderRepository.nextInbox(now)

    // The caller holds the inbox row. Its new availability time doubles as a claim token.
    fun reservePermissionCheck(id: Long, until: LocalDateTime) {
        check(jdbc.update("""UPDATE activity_webhook_inbox SET available_at = ?
            WHERE provider = 'GARMIN' AND id = ? AND status = 'PENDING'""", until, id) == 1)
    }

    fun lockPermissionCheck(id: Long, until: LocalDateTime): Boolean =
        jdbc.queryForList("""SELECT id FROM activity_webhook_inbox
            WHERE provider = 'GARMIN' AND id = ? AND status = 'PENDING' AND available_at = ? FOR UPDATE""",
            Long::class.java, id, until).isNotEmpty()

    fun completeInbox(id: Long, now: Instant) = activityProviderRepository.completeInbox(id, now)

    fun failInbox(id: Long, now: Instant) = activityProviderRepository.failInbox(id, now)

    fun cleanup(now: Instant) = activityProviderRepository.cleanup(now)
}

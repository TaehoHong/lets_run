package com.example.running.domain.garmin.service

import com.example.running.domain.garmin.repository.GarminConnection
import com.example.running.domain.garmin.repository.GarminInbox
import com.example.running.domain.garmin.service.dto.GarminWebhook
import com.example.running.domain.garmin.repository.GarminConnectionStatus
import com.example.running.domain.garmin.repository.GarminRepository
import com.example.running.domain.running.controller.dto.ImportRunningBatchRequest
import com.example.running.domain.running.service.RunningImportService
import com.example.running.domain.user.repository.UserRepository
import com.example.running.domain.user.service.UserConfigurationService
import com.example.running.exception.GarminApiException
import com.example.running.exception.RunningValidationException
import com.fasterxml.jackson.databind.ObjectMapper
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.support.TransactionTemplate
import org.springframework.transaction.TransactionDefinition
import java.time.Instant
import java.time.LocalDateTime
import java.time.temporal.ChronoUnit
import java.time.ZoneOffset

@Service
class GarminInboxWorker(
    private val repository: GarminRepository,
    private val cipher: GarminTokenCipher,
    private val mapper: ObjectMapper,
    private val activities: GarminActivityMapper,
    private val imports: RunningImportService,
    private val users: UserRepository,
    private val configurations: UserConfigurationService,
    private val api: GarminApiClient,
    private val transaction: TransactionTemplate,
) {
    private val logger = LoggerFactory.getLogger(javaClass)
    // Connection reads precede the user lock; later balance/league reads must see its latest commit.
    private val processingTransaction = TransactionTemplate(checkNotNull(transaction.transactionManager), transaction).apply {
        isolationLevel = TransactionDefinition.ISOLATION_READ_COMMITTED
    }

    fun processOne(): Boolean {
        var claimedId: Long? = null
        var pending: PermissionCheck? = null
        return try {
            val found = processingTransaction.execute {
                val inbox = repository.nextInbox(Instant.now()) ?: return@execute false
                claimedId = inbox.id
                require(inbox.payload.length <= GarminInputLimits.MAX_ENCRYPTED_LENGTH) {
                    "Garmin payload exceeds limit"
                }
                val payload = cipher.decrypt(inbox.payload, "inbox:${inbox.hash}")
                require(payload.toByteArray(Charsets.UTF_8).size <= GarminInputLimits.MAX_BYTES) {
                    "Garmin payload exceeds limit"
                }
                val webhook = GarminWebhookPayload.parse(mapper, payload)
                if (webhook.deregistrations.isEmpty() && webhook.userPermissionsChange.isEmpty()) {
                    applyWebhook(inbox, webhook, emptyMap())
                } else {
                    val until = LocalDateTime.now(ZoneOffset.UTC).plusMinutes(1).truncatedTo(ChronoUnit.MILLIS)
                    repository.reservePermissionCheck(inbox.id, until)
                    pending = PermissionCheck(inbox, webhook, until)
                }
                true
            } ?: false
            pending?.let { check ->
                val revoked = revokedConnections(check)
                processingTransaction.executeWithoutResult {
                    if (repository.lockPermissionCheck(check.inbox.id, check.until)) {
                        applyWebhook(check.inbox, check.webhook, revoked)
                    }
                }
            }
            found
        } catch (error: Exception) {
            claimedId?.let { id ->
                transaction.executeWithoutResult {
                    val claim = pending
                    if (claim != null && !repository.lockPermissionCheck(id, claim.until)) return@executeWithoutResult
                    if (error is RunningValidationException) repository.completeInbox(id, Instant.now())
                    else repository.failInbox(id, Instant.now())
                }
            }
            if (error is RunningValidationException) logger.warn("Garmin inbox rejected ({})", error.reason.name)
            else logger.warn("Garmin inbox deferred ({})", error.javaClass.simpleName)
            claimedId != null
        }
    }

    private class PermissionCheck(val inbox: GarminInbox, val webhook: GarminWebhook, val until: LocalDateTime)

    private fun revokedConnections(check: PermissionCheck): Map<String, GarminConnection> {
        val controls = check.webhook.deregistrations + check.webhook.userPermissionsChange
        return controls.map { it.userId }.distinct().mapNotNull { id ->
            val value = repository.connectionByGarminId(id) ?: return@mapNotNull null
            if (value.externalUserId != id || value.status != GarminConnectionStatus.CONNECTED ||
                value.connectedAt == null || check.inbox.createdAt.isBefore(value.connectedAt)) return@mapNotNull null
            val user = users.findById(value.userId).orElse(null) ?: return@mapNotNull null
            if (!user.isEnabled || user.isDeleted) return@mapNotNull null
            val token = cipher.decrypt(checkNotNull(value.accessToken), "connection:${value.userId}:access")
            val granted = try {
                "ACTIVITY_EXPORT" in api.permissions(token)
            } catch (error: GarminApiException) {
                if (error.statusCode !in setOf(400, 401, 403)) throw error
                false
            }
            if (granted) null else id to value
        }.toMap()
    }

    private fun applyWebhook(inbox: GarminInbox, webhook: GarminWebhook, revoked: Map<String, GarminConnection>) {
        val mapped = webhook.activities.mapNotNull { activities.map(it)?.let { activity -> activity to false } } +
            webhook.activityDetails.mapNotNull { activities.map(it)?.let { activity -> activity to false } } +
            webhook.manuallyUpdatedActivities.mapNotNull { activities.map(it)?.let { activity -> activity to true } }
        val controls = webhook.deregistrations + webhook.userPermissionsChange
        val externalIds = (mapped.map { it.first.garminUserId } + controls.map { it.userId }).distinct()
        val connections = externalIds.mapNotNull(repository::connectionByGarminId).associateBy { it.userId }
        connections.keys.sorted().forEach { configurations.getOrCreateForUpdate(it) }
        val active = connections.values.mapNotNull { original ->
            val current = repository.connection(original.userId) ?: return@mapNotNull null
            val user = users.findById(current.userId).orElse(null) ?: return@mapNotNull null
            if (!user.isEnabled || user.isDeleted || current.status != GarminConnectionStatus.CONNECTED ||
                current.connectedAt == null || inbox.createdAt.isBefore(current.connectedAt)) {
                return@mapNotNull null
            }
            current.externalUserId?.let { it to current }
        }.toMap()
        revoked.forEach { (id, checked) ->
            val current = active[id] ?: return@forEach
            if (current.userId == checked.userId && current.connectedAt == checked.connectedAt &&
                current.accessToken == checked.accessToken) {
                repository.setStatus(current.userId, GarminConnectionStatus.RECONNECT_REQUIRED)
            }
        }
        mapped.forEach { (activity, manuallyUpdated) ->
            val value = active[activity.garminUserId] ?: return@forEach
            if (repository.connection(value.userId)?.status != GarminConnectionStatus.CONNECTED) return@forEach
            repository.received(value.userId, inbox.createdAt)
            val result = imports.importGarmin(
                value.userId,
                ImportRunningBatchRequest(listOf(activity.record)),
                checkNotNull(value.connectedAt).atOffset(ZoneOffset.UTC),
                activity.manual || manuallyUpdated,
                receivedAt = inbox.createdAt,
            )
            repository.imported(value.userId, Instant.now(), result.createdCount + result.updatedCount)
        }
        repository.completeInbox(inbox.id, Instant.now())
    }
}

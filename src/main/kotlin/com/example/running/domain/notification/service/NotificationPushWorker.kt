package com.example.running.domain.notification.service

import com.example.running.domain.notification.repository.*
import org.springframework.stereotype.Service
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import java.util.UUID

@Service
class NotificationPushWorker(
    private val queue: NotificationPushRepository,
    private val repository: NotificationRepository,
    private val provider: ExpoPushClient,
    private val develop: DevelopPushTargets? = null,
) {
    fun process(candidates: List<PushCandidate>, now: Instant) = process(candidates, Clock.fixed(now, ZoneOffset.UTC))

    // No @Transactional: claim and final eligibility gate commit before the external requests.
    fun process(candidates: List<PushCandidate>, clock: Clock = Clock.systemUTC()) {
        if (candidates.isEmpty()) return
        require(candidates.size <= 100)
        val lease = UUID.randomUUID().toString()
        val claimedAt = clock.instant()
        queue.claim(candidates, lease, claimedAt)
        val jobs = queue.claimed(candidates.map { it.id }, lease, claimedAt)
        if (jobs.isEmpty()) return
        val outcomes = mutableListOf<PushOutcome>()
        val sendJobs = jobs.filter { it.ticketId == null }
        val content = repository.pushContent(sendJobs, claimedAt)
        val deliveryAt = clock.instant()
        val prepared = sendJobs.filter { job ->
            val resumeAt = job.resumeAt(deliveryAt)
            when {
                job.attemptCount >= 5 -> {
                    outcomes += PushOutcome(job.id, lease, "FAILED", deliveryAt, "ATTEMPTS_EXHAUSTED")
                    false
                }
                !job.validBinding || job.token == null || !job.configuration.allows(job.type) ||
                    develop?.allows(job.userId, job.installationId, job.token) == false ||
                    (job.type == NotificationType.RUNNING_REMINDER && (job.anchor == null ||
                        !NotificationPolicy.isCurrentReminder(job.sourceKey, job.anchor))) || content[job.id] == null -> {
                    outcomes += PushOutcome(job.id, lease, "CANCELLED", deliveryAt)
                    false
                }
                resumeAt != null -> {
                    outcomes += PushOutcome(job.id, lease, "PENDING", resumeAt)
                    false
                }
                else -> true
            }
        }
        val receiptJobs = jobs.filter { it.ticketId != null }
        val deliveryLease = UUID.randomUUID().toString()
        val deliveryJobs = prepared + receiptJobs
        val winners = if (deliveryJobs.isEmpty()) emptySet() else queue.beginDelivery(deliveryJobs, lease, deliveryLease)
        // Acquiring the delivery lease can cross 21:00. Only its owner can return the unused attempt.
        val sendAt = clock.instant()
        val sending = prepared.filter { job ->
            if (job.id !in winners) {
                outcomes += PushOutcome(job.id, lease, "PENDING", sendAt.plusSeconds(1))
                return@filter false
            }
            val resumeAt = job.resumeAt(sendAt) ?: return@filter true
            outcomes += PushOutcome(job.id, deliveryLease, "PENDING", resumeAt, releaseAttempt = true)
            false
        }
        if (sending.isNotEmpty()) {
            val results = provider.send(sending.map { job ->
                val text = content.getValue(job.id)
                PushMessage(job.token!!, text.title, text.body, job.notificationId, job.userId, develop != null)
            })
            val completed = Instant.now()
            sending.zip(results).forEach { (job, result) ->
                outcomes += when {
                    result.ticket != null -> PushOutcome(job.id, deliveryLease, "RECEIPT_PENDING", completed.plusSeconds(900),
                        ticket = result.ticket, ticketCreated = completed)
                    result.error in sendRetryErrors && job.attemptCount + 1 < 5 ->
                        PushOutcome(job.id, deliveryLease, "PENDING", completed.plusSeconds(30L shl job.attemptCount), result.error)
                    else -> PushOutcome(job.id, deliveryLease, "FAILED", completed, result.error ?: "PROVIDER_RESPONSE")
                }
            }
        }
        val polling = receiptJobs.filter { it.id in winners }
        if (polling.isNotEmpty()) {
            val results = provider.receipts(polling.map { it.ticketId!! }.distinct())
            val completed = Instant.now()
            polling.forEach { job ->
                val result = results.getValue(job.ticketId!!)
                val withinReceiptWindow = job.ticketCreated?.let { completed < it.plusSeconds(48 * 3600) } ?: false
                outcomes += when {
                    result.pending && withinReceiptWindow ->
                        PushOutcome(job.id, deliveryLease, "RECEIPT_PENDING", completed.plusSeconds(900))
                    result.pending -> PushOutcome(job.id, deliveryLease, "FAILED", completed, "RECEIPT_UNAVAILABLE")
                    result.error == null -> PushOutcome(job.id, deliveryLease, "PROVIDER_ACCEPTED", completed)
                    result.error == "MessageRateExceeded" && job.attemptCount < 5 ->
                        PushOutcome(job.id, deliveryLease, "PENDING", completed.plusSeconds(30L shl (job.attemptCount - 1)),
                            result.error, clearTicket = true)
                    result.error in receiptRetryErrors && withinReceiptWindow ->
                        PushOutcome(job.id, deliveryLease, "RECEIPT_PENDING", completed.plusSeconds(900), result.error)
                    else -> PushOutcome(job.id, deliveryLease, "FAILED", completed, result.error)
                }
            }
        }
        queue.finish(outcomes)
    }

    private fun PushJob.resumeAt(now: Instant): Instant? =
        if (type == NotificationType.RUNNING_REMINDER) NotificationPolicy.quietHoursEnd(now, configuration.timezone) else null

    private val sendRetryErrors = setOf("PROVIDER_UNAVAILABLE", "PROVIDER_RESPONSE", "PROVIDER_RATE_LIMITED", "MessageRateExceeded", "INTERRUPTED")
    private val receiptRetryErrors = setOf("PROVIDER_UNAVAILABLE", "PROVIDER_RATE_LIMITED", "INTERRUPTED")
}

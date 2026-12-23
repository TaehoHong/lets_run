package com.example.running.domain.notification.service

import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import java.time.temporal.ChronoUnit

object NotificationPolicy {
    private const val FIRST_HOURS = 48L
    private const val SECOND_HOURS = 72L
    private val DEFAULT_ZONE = ZoneId.of("Asia/Seoul")
    private val QUIET_START = LocalTime.of(21, 0)
    private val QUIET_END = LocalTime.of(9, 0)

    fun firstReminderAt(anchor: Instant): Instant = anchor.plus(FIRST_HOURS, ChronoUnit.HOURS)

    /** A late first reminder drops the second one once its time has also passed. */
    fun followingReminderAt(anchor: Instant, due: Instant, now: Instant = due): Instant? =
        if (roundHours(anchor, due) == FIRST_HOURS) secondReminderAt(anchor).takeIf { it > now } else null

    fun reminderKey(anchor: Instant, due: Instant): String = reminderKey(anchor, roundHours(anchor, due))

    fun isCurrentReminder(sourceKey: String, anchor: Instant): Boolean =
        listOf(FIRST_HOURS, SECOND_HOURS).any { sourceKey == reminderKey(anchor, it) }

    /** End of the local quiet hours (21:00-09:00) containing [now], or null during the day. */
    fun quietHoursEnd(now: Instant, timezone: String?): Instant? {
        val local = now.atZone(timezone?.let(ZoneId::of) ?: DEFAULT_ZONE)
        val date = when {
            local.toLocalTime() < QUIET_END -> local.toLocalDate()
            local.toLocalTime() >= QUIET_START -> local.toLocalDate().plusDays(1)
            else -> return null
        }
        return date.atTime(QUIET_END).atZone(local.zone).toInstant()
    }

    private fun secondReminderAt(anchor: Instant): Instant = anchor.plus(SECOND_HOURS, ChronoUnit.HOURS)

    // Quiet hours can move a due time later, so the round is a range rather than an exact offset.
    private fun roundHours(anchor: Instant, due: Instant): Long {
        require(due >= firstReminderAt(anchor))
        return if (due < secondReminderAt(anchor)) FIRST_HOURS else SECOND_HOURS
    }

    private fun reminderKey(anchor: Instant, hours: Long) = "RUNNING_REMINDER:${anchor.epochSecond}:$hours"
}

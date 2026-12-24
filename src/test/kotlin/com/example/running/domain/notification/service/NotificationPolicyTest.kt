package com.example.running.domain.notification.service

import org.junit.jupiter.api.Test
import java.time.Instant
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class NotificationPolicyTest {
    @Test
    fun `completion schedules 48 hours and first generation schedules 72 hours from the same run`() {
        val anchor = Instant.parse("2026-10-10T03:00:00Z")
        val first = NotificationPolicy.firstReminderAt(anchor)
        assertEquals(Instant.parse("2026-10-12T03:00:00Z"), first)
        assertEquals(Instant.parse("2026-10-13T03:00:00Z"), NotificationPolicy.followingReminderAt(anchor, first))
    }

    @Test
    fun `second generation clears the next date`() {
        val anchor = Instant.parse("2026-10-10T03:00:00Z")
        assertEquals(null, NotificationPolicy.followingReminderAt(anchor, Instant.parse("2026-10-13T03:00:00Z")))
    }

    @Test
    fun `new run invalidates both queued reminders from an older run`() {
        val anchor = Instant.parse("2026-10-10T03:00:00Z")
        val firstKey = NotificationPolicy.reminderKey(anchor, Instant.parse("2026-10-12T03:00:00Z"))
        val secondKey = NotificationPolicy.reminderKey(anchor, Instant.parse("2026-10-13T03:00:00Z"))
        assertTrue(NotificationPolicy.isCurrentReminder(firstKey, anchor))
        assertTrue(NotificationPolicy.isCurrentReminder(secondKey, anchor))
        val newRun = Instant.parse("2026-10-12T15:00:00Z")
        assertFalse(NotificationPolicy.isCurrentReminder(firstKey, newRun))
        assertFalse(NotificationPolicy.isCurrentReminder(secondKey, newRun))
    }

    @Test
    fun `quiet hours run from 21 to 9 in the runner's zone and default to Seoul`() {
        fun end(now: String, zone: String?) = NotificationPolicy.quietHoursEnd(Instant.parse(now), zone)
        val morning = Instant.parse("2026-10-13T00:00:00Z")
        assertEquals(null, end("2026-10-12T11:59:59Z", "Asia/Seoul"))
        assertEquals(morning, end("2026-10-12T12:00:00Z", "Asia/Seoul"))
        assertEquals(morning, end("2026-10-12T23:59:59Z", null))
        assertEquals(null, end("2026-10-13T00:00:00Z", null))
        assertEquals(null, end("2026-10-12T18:00:00Z", "America/New_York"))
        assertEquals(Instant.parse("2026-10-13T13:00:00Z"), end("2026-10-13T02:00:00Z", "America/New_York"))
        // Clocks go back on 1 November; the reminder still waits for 9:00 local time.
        assertEquals(Instant.parse("2026-11-01T14:00:00Z"), end("2026-11-01T02:00:00Z", "America/New_York"))
    }

    @Test
    fun `a reminder moved to the morning keeps its round and schedules the second one`() {
        val anchor = Instant.parse("2026-10-10T12:00:00Z")
        val morning = NotificationPolicy.quietHoursEnd(NotificationPolicy.firstReminderAt(anchor), "Asia/Seoul")!!
        assertEquals(NotificationPolicy.reminderKey(anchor, NotificationPolicy.firstReminderAt(anchor)),
            NotificationPolicy.reminderKey(anchor, morning))
        assertEquals(Instant.parse("2026-10-13T12:00:00Z"), NotificationPolicy.followingReminderAt(anchor, morning))
    }

    @Test
    fun `a first reminder handled after 72 hours does not queue a second one`() {
        val anchor = Instant.parse("2026-10-10T03:00:00Z")
        assertEquals(null, NotificationPolicy.followingReminderAt(anchor, NotificationPolicy.firstReminderAt(anchor),
            Instant.parse("2026-10-20T03:00:00Z")))
    }
}

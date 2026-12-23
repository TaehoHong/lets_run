package com.example.running.domain.notification.service

import com.example.running.domain.league.service.LeagueRankDropped
import com.example.running.domain.notification.repository.*
import com.example.running.exception.ApiException
import org.springframework.context.ApplicationEventPublisher
import org.springframework.http.HttpStatus
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.time.DateTimeException
import java.time.Instant
import java.time.ZoneId

@Service
class NotificationService(
    private val repository: NotificationRepository,
    private val events: ApplicationEventPublisher,
) {
    @Transactional
    fun recordCompletion(userId: Long, end: Instant) = repository.recordCompletion(userId, end)

    @Transactional
    fun generateReminder(state: ReminderState, now: Instant = Instant.now()): Boolean {
        if (state.next > now) return false
        NotificationPolicy.quietHoursEnd(now, state.timezone)?.let { morning ->
            repository.advanceReminder(state, morning)
            return false
        }
        val key = NotificationPolicy.reminderKey(state.anchor, state.next)
        if (!repository.advanceReminder(state,
                NotificationPolicy.followingReminderAt(state.anchor, state.next, now))) return false
        if (!repository.isActive(state.userId)) return true
        val id = createLocalized(state.userId, NotificationType.RUNNING_REMINDER, key, null, now)
        events.publishEvent(NotificationsReadyForPush(listOf(id)))
        return true
    }

    @Transactional
    fun leagueResult(userId: Long, participantId: Long, rank: Int) {
        if (!repository.isActive(userId)) return
        val id = createLocalized(userId, NotificationType.LEAGUE_RESULT, "LEAGUE_RESULT:$participantId",
            participantId, Instant.now(), rank.toString())
        events.publishEvent(NotificationsReadyForPush(listOf(id)))
    }

    @Transactional(propagation = Propagation.MANDATORY)
    fun createRankDrop(event: LeagueRankDropped, type: NotificationType, key: String): Long =
        createLocalized(event.userId, type, key, event.participantId, Instant.now())

    private fun createLocalized(userId: Long, type: NotificationType, key: String, participantId: Long?,
                                now: Instant, vararg arguments: String): Long {
        val id = repository.createNotification(userId, type, key, null, participantId, now)
        repository.enabledLanguages().forEach { (language, languageId) ->
            repository.addTranslation(id, languageId, NotificationMessages.render(type, language, arguments))
        }
        return id
    }

    @Transactional(readOnly = true)
    fun configuration(userId: Long): NotificationConfiguration {
        requireActive(userId)
        return repository.configuration(userId)
    }

    @Transactional
    fun configure(userId: Long, value: NotificationConfiguration): NotificationConfiguration {
        requireActive(userId, forUpdate = true)
        if (value.pushEnabled && value.timezone == null) badRequest("Timezone is required")
        value.timezone?.let(::validateTimezone)
        repository.saveConfiguration(userId, value)
        return value
    }

    @Transactional
    fun patchConfiguration(userId: Long, value: NotificationConfigurationPatch): NotificationConfiguration {
        requireActive(userId, forUpdate = true)
        value.timezone?.let(::validateTimezone)
        repository.patchConfiguration(userId, value)
        val saved = repository.configuration(userId)
        if (saved.pushEnabled && saved.timezone == null) badRequest("Timezone is required")
        return saved
    }

    @Transactional
    fun updateTimezone(userId: Long, timezone: String) {
        requireActive(userId, forUpdate = true)
        validateTimezone(timezone)
        repository.updateTimezone(userId, timezone)
    }

    @Transactional
    fun bindDevice(userId: Long, installationId: String, token: String?, platform: String, language: String): DeviceBinding {
        requireActive(userId)
        val languageId = repository.languageId(language) ?: badRequest("Unsupported language")
        return repository.bindDevice(userId, installationId, token, platform, languageId)
    }

    @Transactional
    fun unbindDevice(userId: Long, installationId: String, version: Long) = repository.unbindDevice(userId, installationId, version)

    @Transactional
    fun detachAllDevices(userId: Long) = repository.detachAllDevices(userId)

    @Transactional(readOnly = true)
    fun inbox(userId: Long, language: String, cursor: Long?, size: Int, type: NotificationType? = null): List<InboxNotification> {
        requireActive(userId)
        if (size !in 1..100 || (cursor != null && cursor <= 0)) badRequest("Invalid pagination")
        return repository.inbox(userId, language, cursor, size + 1, Instant.now(), type = type)
    }

    @Transactional
    fun open(userId: Long, id: Long, language: String): InboxNotification {
        requireActive(userId)
        val now = Instant.now()
        val item = repository.inbox(userId, language, null, 1, now, id).firstOrNull()
            ?: throw ApiException("Notification not found", HttpStatus.NOT_FOUND)
        repository.markRead(userId, id, now)
        return item.copy(readDatetime = item.readDatetime ?: now)
    }

    @Transactional
    fun createNotice(adminId: Long, texts: List<NotificationText>): Long {
        requireAdmin(adminId)
        val codes = texts.map { it.language }
        val languages = repository.enabledLanguages()
        if (texts.isEmpty() || codes.toSet().size != codes.size || !codes.containsAll(languages.keys)) {
            badRequest("Provide one translation for each enabled language")
        }
        val translations = texts.map { text ->
            if (text.title.isBlank() || text.title.length > 255 || text.body.isBlank() || text.body.toByteArray().size > 65535) {
                badRequest("Invalid notice text")
            }
            (languages[text.language] ?: badRequest("Unsupported language")) to text
        }
        val id = repository.createNotice()
        translations.forEach { (languageId, text) -> repository.addNoticeTranslation(id, languageId, text) }
        return id
    }

    @Transactional
    fun publishNotice(adminId: Long, id: Long) {
        requireAdmin(adminId)
        val now = Instant.now()
        if (!repository.publishNotice(id, now)) {
            if (repository.noticeStatus(id) == null) throw ApiException("Notice not found", HttpStatus.NOT_FOUND)
            return
        }
        // One transaction and repeatable-read snapshot: publication and recipient creation are all-or-nothing.
        var cursor = 0L
        while (true) {
            val users = repository.activeUserIds(cursor)
            if (users.isEmpty()) break
            val recipients = repository.createNoticeRecipients(users, id, now)
            events.publishEvent(NotificationsReadyForPush(recipients))
            cursor = users.last()
        }
    }

    @Transactional
    fun purgeExpired(now: Instant) = repository.deleteExpired(repository.expiredIds(now))

    private fun requireActive(userId: Long, forUpdate: Boolean = false) {
        if (!repository.isActive(userId, forUpdate)) throw ApiException("Account unavailable", HttpStatus.FORBIDDEN)
    }

    private fun requireAdmin(userId: Long) {
        if (!repository.isAdmin(userId)) throw ApiException("Administrator required", HttpStatus.FORBIDDEN)
    }

    private fun validateTimezone(timezone: String) {
        if (timezone.isBlank() || timezone.length > 64) badRequest("Invalid timezone")
        try { ZoneId.of(timezone) } catch (_: DateTimeException) { badRequest("Invalid timezone") }
    }

    private fun badRequest(message: String): Nothing = throw ApiException(message, HttpStatus.BAD_REQUEST)
}

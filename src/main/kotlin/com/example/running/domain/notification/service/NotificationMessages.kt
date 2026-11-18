package com.example.running.domain.notification.service

import com.example.running.domain.notification.repository.NotificationText
import com.example.running.domain.notification.repository.NotificationType
import org.springframework.context.support.ResourceBundleMessageSource
import java.util.Locale

internal object NotificationMessages {
    private val messages = ResourceBundleMessageSource().apply {
        setBasename("i18n.notifications")
        setDefaultEncoding("UTF-8")
        setFallbackToSystemLocale(false)
    }

    fun render(type: NotificationType, language: String, arguments: Array<out String>): NotificationText {
        val locale = Locale.forLanguageTag(language)
        return NotificationText(language,
            messages.getMessage("${type.name}.title", null, locale),
            messages.getMessage("${type.name}.body", arguments, locale))
    }
}

package com.example.running.domain.notification.service

import org.springframework.beans.factory.annotation.Value
import org.springframework.context.annotation.Profile
import org.springframework.stereotype.Component

@Component
@Profile("develop")
class DevelopPushTargets(@Value("\${DEVELOP_PUSH_TARGETS:}") approved: String) {
    // Registration alone cannot authorize a real send on the shared Expo project.
    private val targets = approved.split(',').map(String::trim).toSet()

    fun allows(userId: Long, installationId: String, token: String): Boolean =
        "$userId:$installationId:$token" in targets
}

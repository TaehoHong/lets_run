package com.example.running.domain.payment.config

import com.example.running.domain.payment.enums.StorePlatformCode
import org.springframework.core.env.Environment
import org.springframework.stereotype.Component

@Component
class StoreContext(properties: PaymentProperties, environment: Environment) {
    val appId = properties.appId
    val production = environment.matchesProfiles("production")

    val hasCredentials = properties.encryptionKey.isNotBlank() && appId.isNotBlank() &&
        environment.activeProfiles.singleOrNull() in setOf("develop", "production")

    val environments = StorePlatformCode.entries.map(::environment).distinct()

    fun environment(platform: StorePlatformCode) = if (production) "PRODUCTION" else platform.testEnvironment
}

package com.example.running.config

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.springframework.boot.env.YamlPropertySourceLoader
import org.springframework.core.io.ClassPathResource
import org.springframework.mock.env.MockEnvironment
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DeploymentEnvironmentTest {
    private fun configured(name: String): MockEnvironment = MockEnvironment().apply {
        setActiveProfiles(name)
        for (file in listOf("application-$name.yml", "application.yml")) {
            propertySources.addLast(YamlPropertySourceLoader().load(file, ClassPathResource(file)).single())
        }
        setProperty("DB_USER", if (name == "develop") "running_develop" else "synthetic")
        setProperty("DB_HOST", "test.invalid")
        setProperty("DB_PASSWORD", "synthetic")
        setProperty("TOKEN_SECRET", "synthetic")
        setProperty("GARMIN_ENABLED", (name == "production").toString())
        if (name == "develop") setProperty("RUNTAEHO_TEST_LOGIN_ACCOUNTS", "synthetic")
        if (name == "production") {
            setProperty("GARMIN_WEBHOOK_TOKEN", "test")
            setProperty("GARMIN_REDIRECT_URI", "https://dev-api-run-taeho.com:12643/api/v1/garmin/callback")
        }
    }

    @Test
    fun profilesAndOverrides() {
        DeploymentEnvironment.validate(configured("develop"))
        DeploymentEnvironment.validate(configured("production"))
        for (profiles in listOf(emptyArray(), arrayOf("dev"), arrayOf("production", "develop"))) {
            val env = configured("develop").apply { setActiveProfiles(*profiles) }
            assertFailsWith<IllegalArgumentException> { DeploymentEnvironment.validate(env) }
        }
        for ((key, bad) in mapOf(
            "DB_USER" to "root", "spring.datasource.url" to "jdbc:mariadb://test.invalid:3306/running",
            "spring.datasource.hikari.jdbc-url" to "jdbc:unexpected",
            "credentials.file-path.google" to "credentials/GoogleCredential.json",
            "credentials.file-path.apple" to "credentials/AppleCredential.json",
            "GARMIN_ENABLED" to "true", "GARMIN_CLIENT_SECRET" to "test",
            "runtaeho.mcp.enabled" to "true", "garmin.redirect-uri" to "https://dev-api-run-taeho.com:12643/api/v1/garmin/callback",
        )) {
            assertFailsWith<IllegalArgumentException>(key) {
                DeploymentEnvironment.validate(configured("develop").withProperty(key, bad))
            }
        }
    }

    @Test
    fun `both profiles require Flyway on the application database and keep Hibernate DDL disabled`() {
        for (profile in listOf("develop", "production")) {
            assertEquals("true", configured(profile).getProperty("spring.flyway.enabled"))
            for ((key, value) in mapOf(
                "spring.flyway.enabled" to "false",
                "spring.flyway.url" to "jdbc:mariadb://test.invalid:3306/other",
                "spring.jpa.hibernate.ddl-auto" to "update",
            )) {
                assertFailsWith<IllegalArgumentException>("$profile: $key") {
                    DeploymentEnvironment.validate(configured(profile).withProperty(key, value))
                }
            }
        }
    }

    @Test
    fun workerHandover(@TempDir dir: Path) {
        val path = dir.resolve("active")
        val blue = DevelopSchedulerGate("blue")
        val green = DevelopSchedulerGate("green")
        assertFalse(blue.isActive(path))
        Files.writeString(path, "blue")
        assertTrue(blue.isActive(path))
        assertFalse(green.isActive(path))
        Files.writeString(path, "paused")
        assertFalse(blue.isActive(path) || green.isActive(path))
        Files.writeString(path, "green")
        assertTrue(green.isActive(path))
        assertFalse(blue.isActive(path))
    }
}

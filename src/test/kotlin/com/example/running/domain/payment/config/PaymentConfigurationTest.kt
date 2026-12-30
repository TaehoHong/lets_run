package com.example.running.domain.payment.config

import com.example.running.domain.payment.enums.StorePlatformCode
import com.example.running.domain.payment.exception.StoreUnavailableException
import com.example.running.domain.payment.service.PaymentTokenCipher
import com.example.running.domain.payment.store.ApplePurchaseVerifier
import com.example.running.domain.payment.store.GooglePurchaseVerifier
import com.example.running.domain.payment.store.StoreVerifierRegistry
import com.fasterxml.jackson.module.kotlin.jacksonObjectMapper
import java.nio.file.Files
import java.nio.file.Path
import java.security.KeyPairGenerator
import java.util.Base64
import kotlin.test.*
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.springframework.boot.context.properties.EnableConfigurationProperties
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer
import org.springframework.boot.test.context.runner.ApplicationContextRunner
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.context.annotation.Import
import org.springframework.core.env.SystemEnvironmentPropertySource

class PaymentConfigurationTest {
    @Configuration
    @EnableConfigurationProperties(PaymentProperties::class)
    @Import(StoreContext::class, PaymentTokenCipher::class, StoreVerifierRegistry::class,
        ApplePurchaseVerifier::class, GooglePurchaseVerifier::class)
    class Config {
        @Bean fun mapper() = jacksonObjectMapper()
    }

    private val context = ApplicationContextRunner().withUserConfiguration(Config::class.java)
        .withInitializer { it.environment.setActiveProfiles("develop") }

    @Test
    fun `server starts without payment properties and exposes no store`() {
        context.run {
            val stores = it.getBean(StoreVerifierRegistry::class.java)
            assertTrue(stores.platforms.isEmpty())
            assertTrue(stores.acknowledgementPlatforms.isEmpty())
            StorePlatformCode.entries.forEach { platform ->
                assertFailsWith<StoreUnavailableException> { stores.get(platform) }
            }
        }
    }

    @Test
    fun `empty or malformed credentials never enable a store`(@TempDir dir: Path) {
        val credentials = Files.createFile(dir.resolve("empty.json"))
        val key = Files.writeString(dir.resolve("invalid.p8"), "not a private key")
        context.withPropertyValues(
            "billing.app-id=test.app",
            "billing.encryption-key=${Base64.getEncoder().encodeToString(ByteArray(32))}",
            "billing.google.credentials-path=$credentials",
            "billing.apple.issuer-id=test",
            "billing.apple.key-id=test",
            "billing.apple.signing-key-path=$key",
            "billing.apple.root-certificate-paths[0]=$key"
        ).run { assertTrue(it.getBean(StoreVerifierRegistry::class.java).platforms.isEmpty()) }
    }

    @Test
    fun `development config tree with Play credentials registers only Play`(@TempDir dir: Path) {
        val privateKey = KeyPairGenerator.getInstance("RSA").generateKeyPair().private
        val key = Base64.getEncoder().encodeToString(privateKey.encoded)
        val credentials = Files.writeString(dir.resolve("publisher.json"), """
            {"type":"service_account","project_id":"test","client_id":"123",
             "client_email":"test@example.test","private_key_id":"test",
             "private_key":"-----BEGIN PRIVATE KEY-----\n$key\n-----END PRIVATE KEY-----\n"}
        """.trimIndent())
        val config = Files.createDirectories(dir.resolve("config/billing"))
        Files.writeString(config.resolve("encryption-key"), Base64.getEncoder().encodeToString(ByteArray(32)))
        Files.writeString(config.resolve("google.credentials-path"), credentials.toString())
        val variables = mapOf(
            "SPRING_CONFIG_IMPORT" to "configtree:${config.parent}/",
            "BILLING_APPID" to "com.runtaeho.runtaeho.dev"
        )
        context.withInitializer {
            it.environment.propertySources.addFirst(SystemEnvironmentPropertySource("deploy-systemEnvironment", variables))
            ConfigDataApplicationContextInitializer().initialize(it)
        }.run {
            assertEquals("com.runtaeho.runtaeho.dev", it.getBean(StoreContext::class.java).appId)
            val stores = it.getBean(StoreVerifierRegistry::class.java)
            assertEquals(setOf(StorePlatformCode.GOOGLE_PLAY), stores.platforms)
            assertEquals(stores.platforms, stores.acknowledgementPlatforms)
            assertFailsWith<StoreUnavailableException> { stores.get(StorePlatformCode.APP_STORE) }
        }
    }
}

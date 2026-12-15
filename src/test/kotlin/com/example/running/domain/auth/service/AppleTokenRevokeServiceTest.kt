package com.example.running.domain.auth.service

import com.example.running.config.properties.Credential
import org.junit.jupiter.api.Test
import org.mockito.Mockito.*
import org.springframework.http.HttpStatus
import org.springframework.web.reactive.function.client.ClientResponse
import org.springframework.web.reactive.function.client.WebClient
import reactor.core.publisher.Mono
import java.time.Duration
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AppleTokenRevokeServiceTest {
    private val secrets = mock(AppleClientSecretService::class.java).apply {
        `when`(getCredential()).thenReturn(Credential("client", "secret"))
    }

    @Test
    fun `only a successful provider response confirms revocation including an empty 200`() {
        val statuses = listOf(HttpStatus.OK, HttpStatus.FOUND, HttpStatus.BAD_GATEWAY, HttpStatus.OK).iterator()
        val builder = WebClient.builder().exchangeFunction {
            Mono.just(ClientResponse.create(statuses.next()).build())
        }
        val service = AppleTokenRevokeService(secrets, builder)
        assertFalse(service.revokeTokens(listOf("first", "second")))
        assertFalse(service.revokeTokens(listOf("token")))
        assertTrue(service.revokeTokens(listOf("token")))
    }

    @Test
    fun `a provider reply beyond the deadline cannot authorize withdrawal`() {
        val builder = WebClient.builder().exchangeFunction {
            Mono.delay(Duration.ofMillis(500)).map { ClientResponse.create(HttpStatus.OK).build() }
        }
        val service = AppleTokenRevokeService(secrets, builder)
        assertFalse(service.revokeTokens(listOf("token"), Duration.ofMillis(50)))
    }
}

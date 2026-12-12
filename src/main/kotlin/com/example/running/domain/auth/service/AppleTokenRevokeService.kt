package com.example.running.domain.auth.service

import io.github.oshai.kotlinlogging.KotlinLogging
import org.springframework.stereotype.Service
import org.springframework.web.reactive.function.BodyInserters
import org.springframework.web.reactive.function.client.WebClient
import reactor.core.publisher.Flux
import reactor.core.publisher.Mono
import java.time.Duration

@Service
class AppleTokenRevokeService(
    private val appleClientSecretService: AppleClientSecretService,
    builder: WebClient.Builder,
) {
    private val log = KotlinLogging.logger {}
    private val client = builder.build()

    companion object {
        private const val APPLE_REVOKE_URL = "https://appleid.apple.com/auth/revoke"
    }

    // Apply one deadline across all linked accounts while the user's withdrawal is locked.
    fun revokeTokens(refreshTokens: List<String>, timeout: Duration = Duration.ofSeconds(10)): Boolean {
        return runCatching {
            val credential = appleClientSecretService.getCredential()
            Flux.fromIterable(refreshTokens).concatMap { token ->
                val form = BodyInserters.fromFormData("client_id", credential.clientId)
                    .with("client_secret", credential.clientSecret)
                    .with("token", token)
                    .with("token_type_hint", "refresh_token")
                client.post().uri(APPLE_REVOKE_URL).body(form)
                    .exchangeToMono { response -> Mono.just(response.statusCode().is2xxSuccessful) }
            }.all { it }.block(timeout) == true
        }.onFailure { exception ->
            log.error { "Failed to revoke Apple token (${exception.javaClass.simpleName})" }
        }.getOrDefault(false)
    }
}

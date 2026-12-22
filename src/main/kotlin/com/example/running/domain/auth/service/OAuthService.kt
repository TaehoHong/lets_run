package com.example.running.domain.auth.service

import com.example.running.config.properties.Credential
import com.example.running.config.properties.CredentialProperties
import com.example.running.config.properties.OAuthProperties
import com.example.running.config.properties.OAuthUrl
import com.example.running.domain.auth.service.dto.OAuthAccountInfoDto
import com.example.running.domain.auth.service.dto.OAuthLoginResultDto
import com.example.running.domain.auth.service.dto.OAuthTokenDto
import com.example.running.domain.common.enums.AccountTypeName
import com.example.running.security.service.TokenService
import com.example.running.utils.WebClientUtils
import com.fasterxml.jackson.databind.ObjectMapper
import io.github.oshai.kotlinlogging.KotlinLogging
import org.springframework.stereotype.Service
import org.springframework.util.LinkedMultiValueMap

@Service
class OAuthService(
    private val oAuthProperties: OAuthProperties,
    private val appleClientSecretService: AppleClientSecretService,
    private val tokenService: TokenService,
    private val objectMapper: ObjectMapper
) {
    private val GRANT_TYPE = "authorization_code"
    private val log = KotlinLogging.logger {}

    /**
     * OAuth 로그인 처리
     * @return 계정 정보와 refresh token을 포함한 결과
     */
    fun getOAuthLoginResult(accountType: AccountTypeName, code: String): OAuthLoginResultDto = try {
        val token = requestToken(accountType, code)
        val content = tokenService.decodeTokenPayload(token.idToken)
        val accountInfo = objectMapper.readValue(content, OAuthAccountInfoDto::class.java)
        OAuthLoginResultDto(accountInfo = accountInfo, refreshToken = token.refreshToken)
    } catch (exception: Exception) {
        // Provider and decoder errors may contain the authorization code or token response.
        log.error { "OAuth login failed (${exception.javaClass.simpleName})" }
        throw IllegalStateException("OAuth login failed")
    }

    private fun requestToken(accountType: AccountTypeName, code: String): OAuthTokenDto {
        val (tokenUrl, _) = getURL(accountType)
        val (clientId, clientSecret) = getCredential(accountType)
        val form = LinkedMultiValueMap<String, String>().apply {
            add("client_id", clientId)
            add("client_secret", clientSecret)
            add("grant_type", GRANT_TYPE)
            add("code", code)
        }
        return objectMapper.readValue(WebClientUtils.postForm(tokenUrl, form), OAuthTokenDto::class.java)
    }

    private fun getURL(accountType: AccountTypeName): OAuthUrl {
        return when (accountType) {
            AccountTypeName.GOOGLE -> oAuthProperties.google
            AccountTypeName.APPLE -> oAuthProperties.apple
            AccountTypeName.SELF -> error("Unsupported OAuth provider")
        }
    }

    private fun getCredential(accountType: AccountTypeName): Credential {
        return when (accountType) {
            AccountTypeName.GOOGLE -> CredentialProperties.googleCredential
            AccountTypeName.APPLE -> appleClientSecretService.getCredential()
            AccountTypeName.SELF -> error("Unsupported OAuth provider")
        }
    }
}

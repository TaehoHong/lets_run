package com.example.running.domain.auth.controller

import com.example.running.domain.activitylog.aspect.RecordActivityLog
import com.example.running.domain.activitylog.model.ActivityLogType
import com.example.running.domain.auth.controller.dto.LoginRequest
import com.example.running.domain.auth.controller.dto.TokenResponse
import com.example.running.domain.auth.service.UserSignUpService
import com.example.running.domain.user.service.UserAgreementService
import com.example.running.exception.ApiError
import com.example.running.exception.ApiException
import com.example.running.security.service.TokenService
import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.module.kotlin.readValue
import jakarta.validation.Valid
import org.springframework.beans.factory.annotation.Value
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.context.annotation.Profile
import org.springframework.security.crypto.password.PasswordEncoder
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RestController
import java.util.Locale

@RestController
@Profile("test-login & (local | dev | staging) & !prod & !production")
@ConditionalOnProperty(name = ["RUNTAEHO_TEST_LOGIN_ACCOUNTS"])
class TestLoginController(
    @Value("\${RUNTAEHO_TEST_LOGIN_ACCOUNTS}") accountsJson: String,
    objectMapper: ObjectMapper,
    private val passwordEncoder: PasswordEncoder,
    private val userSignUpService: UserSignUpService,
    private val userAgreementService: UserAgreementService,
    private val tokenService: TokenService,
) {
    private val accounts: Map<String, String> = runCatching {
        objectMapper.readValue<Map<String, String>>(accountsJson)
    }.getOrElse { throw IllegalArgumentException("Invalid test login account configuration") }

    init {
        require(accounts.isNotEmpty() && accounts.all { (email, hash) ->
            email == normalizeEmail(email) && email.length <= 128 &&
                email.matches(Regex("[^@\\s]+@[^@\\s]+")) &&
                hash.matches(Regex("\\\$2[aby]\\\$11\\\$[./A-Za-z0-9]{53}"))
        }) { "Invalid test login account configuration" }
    }

    private val dummyHash = passwordEncoder.encode("Placeholder for an unregistered test account")

    @PostMapping(TEST_LOGIN_PATH)
    @RecordActivityLog(ActivityLogType.LOGIN)
    fun login(@Valid @RequestBody request: LoginRequest): TokenResponse {
        val email = normalizeEmail(request.email)
        val hash = accounts[email]
        if (request.password.toByteArray().size > 72 ||
            !passwordEncoder.matches(request.password, hash ?: dummyHash) || hash == null
        ) {
            throw ApiException(ApiError.INVALID_TEST_LOGIN)
        }

        val user = userSignUpService.signupWithTestEmail(email)
        return tokenService.generateTokens(
            user.id, user.nickname, userAgreementService.isAllTermsAgreed(user.id), user.authorityType,
        )
    }

    private fun normalizeEmail(email: String): String = email.trim().lowercase(Locale.ROOT)

    companion object {
        const val TEST_LOGIN_PATH = "/api/v1/auth/test-login"
    }
}

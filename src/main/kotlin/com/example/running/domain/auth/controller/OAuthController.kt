package com.example.running.domain.auth.controller

import com.example.running.domain.activitylog.model.ActivityLogType
import com.example.running.domain.activitylog.aspect.RecordActivityLog
import com.example.running.domain.auth.controller.dto.TokenResponse
import com.example.running.domain.auth.service.OAuthService
import com.example.running.domain.auth.service.OAuthTokenService
import com.example.running.domain.auth.service.UserSignUpService
import com.example.running.domain.common.enums.AccountTypeName
import com.example.running.domain.user.service.UserAgreementService
import com.example.running.exception.ApiError
import com.example.running.exception.ApiException
import com.example.running.security.service.TokenService
import io.swagger.v3.oas.annotations.Operation
import org.springframework.core.env.Environment
import org.springframework.web.bind.annotation.*

@RequestMapping("/api/v1/oauth/{provider}")
@org.springframework.context.annotation.Profile("production", "develop")
@RestController
class OAuthController(
    private val environment: Environment,
    private val oauthService: OAuthService,
    private val tokenService: TokenService,
    private val userSignUpService: UserSignUpService,
    private val userAgreementService: UserAgreementService,
    private val oAuthTokenService: OAuthTokenService
) {

    @Operation(
        summary = "OAuth 로그인/회원가입",
        description = "Google/Apple OAuth2 계정이 없는 경우 회원가입, Apple의 경우 refresh token 저장"
    )
    @GetMapping
    @RecordActivityLog(ActivityLogType.LOGIN)
    fun getToken(@PathVariable provider: String, @RequestParam code: String): TokenResponse {
        val accountTypeName = AccountTypeName.getByNameIgnoreCase(provider)
        if (environment.matchesProfiles("develop") && accountTypeName != AccountTypeName.APPLE) {
            throw ApiException(ApiError.INVALID_REQUEST_ACCOUNT_TYPE)
        }

        return runCatching {
            val loginResult = oauthService.getOAuthLoginResult(accountTypeName, code)

            val userAccount = userSignUpService.signup(accountTypeName, loginResult.accountInfo)
            oAuthTokenService.saveOrUpdate(userAccount, loginResult.refreshToken)

            tokenService.generateTokens(
                userId = userAccount.user.id,
                nickname = userAccount.user.nickname,
                isAgreedOnTerms = userAgreementService.isAllTermsAgreed(userAccount.user.id),
                authorityType = userAccount.user.authorityType
            )
        }.getOrElse {
            throw RuntimeException("OAuth login failed")
        }
    }
}

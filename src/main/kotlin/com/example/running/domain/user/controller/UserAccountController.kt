package com.example.running.domain.user.controller

import com.example.running.domain.auth.service.OAuthService
import com.example.running.domain.user.controller.dto.CreationAccountRequest
import com.example.running.domain.user.controller.dto.UserAccountResponse
import com.example.running.domain.user.service.UserAccountService
import com.example.running.helper.authenticateWithUser
import org.springframework.web.bind.annotation.*

@RequestMapping("/api/v1/users/accounts")
@org.springframework.context.annotation.Profile("production")
@RestController
class UserAccountController(
    private val userAccountService: UserAccountService,
    private val oAuthService: OAuthService,
) {

    @DeleteMapping("/{id}")
    fun deleteAccount(@PathVariable id: Long) {
        authenticateWithUser { userId ->
            userAccountService.hardDelete(id, userId)
        }
    }

    @PostMapping
    fun createAccount(@RequestBody request: CreationAccountRequest): UserAccountResponse {
        return authenticateWithUser { userId ->
            val loginResult = oAuthService.getOAuthLoginResult(request.provider, request.code)

            val userAccount = userAccountService.linkAccount(
                userId, loginResult.accountInfo.email, request.provider, loginResult.refreshToken
            )

            UserAccountResponse(
                id = userAccount.id,
                email = userAccount.email,
                accountType = request.provider
            )
        }
    }
}
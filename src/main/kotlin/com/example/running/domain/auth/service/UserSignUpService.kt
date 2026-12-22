package com.example.running.domain.auth.service

import com.example.running.domain.auth.service.dto.OAuthAccountInfoDto
import com.example.running.domain.auth.service.dto.UserCreationDto
import com.example.running.domain.avatar.service.AvatarService
import com.example.running.domain.common.enums.AccountTypeName
import com.example.running.domain.point.service.UserPointService
import com.example.running.domain.user.entity.UserAccount
import com.example.running.domain.user.service.UserAccountService
import com.example.running.domain.user.service.UserAgreementService
import com.example.running.domain.user.service.UserService
import com.example.running.domain.user.service.generateDefaultNickname
import com.example.running.domain.user.service.dto.UserDto
import com.example.running.exception.ApiError
import com.example.running.exception.ApiException
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional


@Service
class UserSignUpService(
    private val userService: UserService,
    private val userAccountService: UserAccountService,
    private val avatarService: AvatarService,
    private val userPointService: UserPointService,
    private val userAgreementService: UserAgreementService,
) {

    @Transactional(isolation = Isolation.READ_COMMITTED, rollbackFor = [Exception::class])
    fun signup(accountType: AccountTypeName, oAuthAccountInfo: OAuthAccountInfoDto): UserAccount =
        findOrCreate(accountType, oAuthAccountInfo.email, oAuthAccountInfo.nickname)

    @Transactional(isolation = Isolation.READ_COMMITTED, rollbackFor = [Exception::class])
    fun signupWithTestEmail(email: String): UserDto {
        val account = findOrCreate(AccountTypeName.SELF, email, null)
        val user = account.user
        if (!account.isEnabled || !user.isEnabled || user.isDeleted) {
            throw ApiException(ApiError.INVALID_TEST_LOGIN)
        }
        return UserDto(user.id, user.nickname, email, user.authorityType)
    }

    private fun findOrCreate(accountType: AccountTypeName, email: String, nickname: String?): UserAccount {
        // 동일 이메일이 다른 provider로 등록될 수 있으므로 email + accountType + isDeleted=false로 조회
        val existingAccount = userAccountService.getByEmailAndAccountType(email, accountType)

        if (existingAccount != null) return existingAccount
        userAccountService.lockForSignup(accountType)
        return userAccountService.getByEmailAndAccountType(email, accountType)
            ?: createUserAndGetUserAccount(accountType, email, nickname)
    }

    private fun createUserAndGetUserAccount(accountType: AccountTypeName, email: String, nickname: String?): UserAccount {
        val user = userService.save(UserCreationDto(
            email = email,
            nickname = nickname ?: generateDefaultNickname(),
            accountType = accountType,
        ))
        avatarService.createDefault(user.id)
        userPointService.save(userId = user.id)
        userAgreementService.createDefault(user)
        return userAccountService.getByEmailAndAccountType(email, accountType)
            ?: throw ApiException(ApiError.NOT_FOUND_USER_ACCOUNT)
    }
}

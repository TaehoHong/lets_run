package com.example.running.domain.user.service

import com.example.running.domain.avatar.AvatarAssets
import com.example.running.domain.activitylog.service.ActivityLogRetentionService
import com.example.running.domain.auth.service.AppleTokenRevokeService
import com.example.running.domain.auth.service.OAuthTokenService
import com.example.running.domain.auth.service.dto.UserCreationDto
import com.example.running.domain.follow.repository.FollowRepository
import com.example.running.domain.notification.service.NotificationService
import com.example.running.domain.garmin.service.GarminConnectionService
import com.example.running.domain.common.enums.AccountTypeName
import com.example.running.domain.common.enums.AuthorityType
import com.example.running.domain.payment.service.PaymentAccountService
import com.example.running.domain.user.dto.UserDataDto
import com.example.running.domain.user.entity.User
import com.example.running.domain.user.repository.UserRepository
import com.example.running.domain.user.service.dto.UserDto
import com.example.running.exception.ApiError
import com.example.running.exception.ApiException
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.LocalDateTime
import java.time.ZoneOffset

@Service
class UserService(
    private val userAccountService: UserAccountService,
    private val userRepository: UserRepository,
    private val oAuthTokenService: OAuthTokenService,
    private val appleTokenRevokeService: AppleTokenRevokeService,
    private val notificationService: NotificationService,
    private val garminConnectionService: GarminConnectionService,
    private val activityLogRetention: ActivityLogRetentionService,
    private val followRepository: FollowRepository,
    private val paymentAccounts: PaymentAccountService,
) {
    @Transactional(rollbackFor = [Exception::class])
    fun save(userCreationDto: UserCreationDto): User {

        val user = User(
            nickname = userCreationDto.nickname,
            authorityType = AuthorityType.USER
        ).let {
            userRepository.save(it)
        }

        userAccountService.save(
            user = user,
            email = userCreationDto.email,
            password = userCreationDto.password,
            accountType = userCreationDto.accountType
        )
        return user
    }


    fun getUserDataDto(userId: Long): UserDataDto {
        val user = userRepository.getUserDataDtoById(userId)
        user.equippedItems.removeAll { AvatarAssets.hidden(it.name) }
        return user.copy(isAdFree = paymentAccounts.getEntitlements(userId).isAdFree)
    }

    fun getUserDto(id: Long): UserDto {
        return userRepository.findUserDto(id)
            ?:run{ throw ApiException(ApiError.NOT_FOUND_USER) }
    }

    private fun activeUserForUpdate(id: Long): User {
        return userRepository.findByIdForUpdate(id)?.takeIf { it.isEnabled && !it.isDeleted }
            ?: throw ApiException(ApiError.NOT_FOUND_USER)
    }

    /**
     * 프로필 업데이트
     */
    @Transactional
    fun updateProfile(userId: Long, nickname: String?, profileImageUrl: String?): Pair<User, String?> {
        val user = activeUserForUpdate(userId)
        val previous = user.profileImageUrl?.takeIf { profileImageUrl != null && profileImageUrl != it }
        user.updateProfile(nickname, profileImageUrl)
        return user to previous
    }

    /**
     * 회원 탈퇴 (익명화 처리)
     * App Store 요구사항: Apple 계정의 경우 토큰 해제 필수
     */
    @Transactional
    fun withdraw(userId: Long): String? {
        val user = activeUserForUpdate(userId)
        val previous = user.profileImageUrl

        // Apple 계정의 refresh token 해제
        revokeAppleTokens(userId)

        // 사용자 익명화
        user.withdraw()
        followRepository.deleteMember(userId)
        garminConnectionService.stopImport(userId)
        notificationService.detachAllDevices(userId)

        // OAuth 토큰 삭제
        oAuthTokenService.deleteAllByUserId(userId)

        // 연결된 계정도 비활성화
        userAccountService.disableAllByUserId(userId)
        activityLogRetention.schedulePurgeOnWithdrawal(userId, LocalDateTime.now(ZoneOffset.UTC))
        return previous
    }

    /**
     * Apple 계정의 refresh token 해제
     */
    private fun revokeAppleTokens(userId: Long) {
        val tokens = oAuthTokenService.findAllByUserId(userId)
            .filter { it.userAccount.accountType.id == AccountTypeName.APPLE.id }
            .mapNotNull { it.refreshToken }
        if (tokens.isNotEmpty() && !appleTokenRevokeService.revokeTokens(tokens)) {
            throw ApiException(ApiError.APPLE_TOKEN_REVOCATION_FAILED)
        }
    }
}

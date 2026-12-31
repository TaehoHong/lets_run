package com.example.running.domain.auth.service

import com.example.running.domain.auth.entity.OAuthToken
import com.example.running.domain.auth.repository.OAuthTokenRepository
import com.example.running.domain.user.entity.UserAccount
import com.example.running.domain.user.repository.UserRepository
import com.example.running.exception.ApiError
import com.example.running.exception.ApiException
import io.github.oshai.kotlinlogging.KotlinLogging
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional

@Service
class OAuthTokenService(
    private val oAuthTokenRepository: OAuthTokenRepository,
    private val userRepository: UserRepository
) {
    private val log = KotlinLogging.logger {}

    @Transactional(isolation = Isolation.READ_COMMITTED, rollbackFor = [Exception::class])
    fun saveOrUpdate(userAccount: UserAccount, refreshToken: String?) {
        // 탈퇴와 연결 해제는 회원을 먼저 배타 잠금하므로 공유 잠금 뒤에는 계정을 다시 잠글 필요가 없다.
        val userId = userAccount.user.id
        userRepository.findActiveByIdForShare(userId) ?: throw ApiException(ApiError.NOT_FOUND_USER)
        val accountToken = oAuthTokenRepository.findTokenForActiveAccount(userAccount.id, userId)
            ?: throw ApiException(ApiError.NOT_FOUND_USER_ACCOUNT)
        if (accountToken.tokenId != null && accountToken.refreshToken == refreshToken) return
        oAuthTokenRepository.upsertRefreshToken(accountToken.userAccountId, refreshToken)
    }

    @Transactional(propagation = Propagation.MANDATORY)
    fun saveForNewAccount(userAccount: UserAccount, refreshToken: String) {
        oAuthTokenRepository.save(OAuthToken(userAccount, refreshToken))
    }

    /**
     * 사용자 ID로 모든 OAuth 토큰 조회
     */
    @Transactional(readOnly = true)
    fun findAllByUserId(userId: Long): List<OAuthToken> {
        return oAuthTokenRepository.findAllByUserId(userId)
    }

    /**
     * UserAccount ID로 OAuth 토큰 조회
     */
    @Transactional(readOnly = true)
    fun findByUserAccountId(userAccountId: Long): OAuthToken? {
        return oAuthTokenRepository.findByUserAccountId(userAccountId)
    }

    /**
     * 사용자 ID로 모든 OAuth 토큰 삭제
     */
    @Transactional
    fun deleteAllByUserId(userId: Long) {
        oAuthTokenRepository.deleteAllByUserId(userId)
        log.debug { "Deleted all OAuth tokens for userId: $userId" }
    }

    /**
     * UserAccount ID로 OAuth 토큰 삭제
     */
    @Transactional
    fun deleteByUserAccountId(userAccountId: Long) {
        oAuthTokenRepository.deleteByUserAccountId(userAccountId)
        log.debug { "Deleted OAuth token for userAccountId: $userAccountId" }
    }
}

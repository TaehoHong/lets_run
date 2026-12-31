package com.example.running.domain.auth.repository

import com.example.running.domain.auth.entity.OAuthToken
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Modifying
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param
import org.springframework.stereotype.Repository

class ActiveAccountToken(
    val userAccountId: Long,
    val tokenId: Long?,
    val refreshToken: String?
)

@Repository
interface OAuthTokenRepository : JpaRepository<OAuthToken, Long> {

    @Query("""
        select new com.example.running.domain.auth.repository.ActiveAccountToken(
            account.id, token.id, token.refreshToken
        )
        from UserAccount account
        left join OAuthToken token on token.userAccount = account
        where account.id = :userAccountId and account.user.id = :userId
            and account.isEnabled = true and account.isDeleted = false
    """)
    fun findTokenForActiveAccount(userAccountId: Long, userId: Long): ActiveAccountToken?

    @Modifying
    @Query(value = """
        INSERT INTO oauth_token (user_account_id, refresh_token) VALUES (:userAccountId, :refreshToken)
        ON DUPLICATE KEY UPDATE refresh_token = VALUES(refresh_token)
    """, nativeQuery = true)
    fun upsertRefreshToken(@Param("userAccountId") userAccountId: Long, @Param("refreshToken") refreshToken: String?)

    fun findByUserAccountId(userAccountId: Long): OAuthToken?

    @Query("SELECT o FROM OAuthToken o WHERE o.userAccount.user.id = :userId")
    fun findAllByUserId(userId: Long): List<OAuthToken>

    @Modifying
    @Query("DELETE FROM OAuthToken o WHERE o.userAccount.user.id = :userId")
    fun deleteAllByUserId(userId: Long)

    fun deleteByUserAccountId(userAccountId: Long)
}

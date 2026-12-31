package com.example.running.domain.league.repository

import com.example.running.domain.league.entity.UserLeagueInfo
import jakarta.persistence.LockModeType
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Lock
import org.springframework.data.jpa.repository.Modifying
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param
import org.springframework.stereotype.Repository

@Repository
interface UserLeagueInfoRepository : JpaRepository<UserLeagueInfo, Long> {

    fun findByUserId(userId: Long): UserLeagueInfo?

    @Lock(LockModeType.PESSIMISTIC_READ)
    @Query("select profile from UserLeagueInfo profile where profile.user.id = :userId")
    fun findByUserIdForShare(userId: Long): UserLeagueInfo?

    @Modifying
    @Query(value = """
        INSERT INTO user_league_info (user_id, current_tier_id) VALUES (:userId, :tierId)
        ON DUPLICATE KEY UPDATE user_id = user_id
    """, nativeQuery = true)
    fun ensureProfile(@Param("userId") userId: Long, @Param("tierId") tierId: Int)
}

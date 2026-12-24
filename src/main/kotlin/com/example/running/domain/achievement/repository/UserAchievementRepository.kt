package com.example.running.domain.achievement.repository

import com.example.running.domain.achievement.entity.UserAchievement
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Query
import org.springframework.stereotype.Repository

@Repository
interface UserAchievementRepository : JpaRepository<UserAchievement, Long> {

    @Query("select ua.achievement.id from UserAchievement ua where ua.user.id = :userId")
    fun findAchievementIds(userId: Long): Set<Long>
}

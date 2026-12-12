package com.example.running.domain.point.repository

import com.example.running.domain.point.entity.UserPoint
import org.springframework.data.jpa.repository.JpaRepository
import jakarta.persistence.LockModeType
import org.springframework.data.jpa.repository.Lock
import org.springframework.data.jpa.repository.Modifying
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param
import org.springframework.stereotype.Repository

@Repository
interface UserPointRepository: JpaRepository<UserPoint, Long> {
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select p from UserPoint p where p.userId = :userId")
    fun findForUpdate(@Param("userId") userId: Long): UserPoint?

    @Modifying
    @Query(value = "INSERT INTO user_point(user_id, point) VALUES (:userId, 0) ON DUPLICATE KEY UPDATE user_id = user_id", nativeQuery = true)
    fun ensureBalance(@Param("userId") userId: Long)
}

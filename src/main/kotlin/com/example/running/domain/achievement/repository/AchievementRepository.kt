package com.example.running.domain.achievement.repository

import com.example.running.domain.achievement.entity.Achievement
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Query
import org.springframework.stereotype.Repository

@Repository
interface AchievementRepository : JpaRepository<Achievement, Long> {

    @Query("""
        select a from Achievement a join fetch a.category c
        where a.isEnabled = true order by c.displayOrder, a.displayOrder
    """)
    fun findAllEnabled(): List<Achievement>
}

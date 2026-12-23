package com.example.running.domain.achievement.repository

import com.example.running.domain.achievement.entity.Title
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Query
import org.springframework.stereotype.Repository

@Repository
interface TitleRepository : JpaRepository<Title, Long> {

    @Query("""
        select distinct t from Title t left join fetch t.requirements
        where t.isEnabled = true order by t.displayOrder
    """)
    fun findAllEnabled(): List<Title>
}

package com.example.running.domain.avatar.repository

import com.example.running.domain.avatar.entity.Avatar
import jakarta.persistence.LockModeType
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Lock

interface AvatarRepository: JpaRepository<Avatar, Long> {

    fun findByUserIdAndIsMain(userId: Long, isMain: Boolean): Avatar?

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    fun findByUserIdAndId(userId: Long, id: Long): Avatar?

    fun existsByUserIdAndId(userId: Long, id: Long): Boolean
}
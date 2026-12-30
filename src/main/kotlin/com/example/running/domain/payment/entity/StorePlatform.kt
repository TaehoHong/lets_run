package com.example.running.domain.payment.entity

import com.example.running.domain.payment.enums.StorePlatformCode
import jakarta.persistence.*

@Entity
@Table(name = "store_platform")
class StorePlatform(
    @Id
    @Column(name = "id", nullable = false, columnDefinition = "TINYINT UNSIGNED")
    val id: Int,

    @Enumerated(EnumType.STRING)
    @Column(name = "code", nullable = false, columnDefinition = "VARCHAR(32)")
    val code: StorePlatformCode,

    @Column(name = "name", nullable = false, columnDefinition = "VARCHAR(64)")
    val name: String
)

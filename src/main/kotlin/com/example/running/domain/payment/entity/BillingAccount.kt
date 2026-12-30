package com.example.running.domain.payment.entity

import com.example.running.domain.common.entity.CreatedDatetime
import jakarta.persistence.*

@Entity
@Table(name = "billing_account")
class BillingAccount(
    @Id
    @Column(name = "user_id", nullable = false, columnDefinition = "BIGINT UNSIGNED")
    val userId: Long,

    @Column(name = "account_uuid", nullable = false, columnDefinition = "CHAR(36)")
    val accountUuid: String
) : CreatedDatetime()

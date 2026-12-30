package com.example.running.domain.wallet.entity

import com.example.running.domain.common.entity.CreatedDatetime
import com.example.running.domain.wallet.enums.PaidCurrencyChangeType
import jakarta.persistence.*

@Entity
@Table(name = "paid_currency_history")
class PaidCurrencyHistory(
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(columnDefinition = "BIGINT UNSIGNED")
    val id: Long = 0,

    @Column(name = "user_id", nullable = false, columnDefinition = "BIGINT UNSIGNED")
    val userId: Long,

    @Enumerated(EnumType.STRING)
    @Column(name = "change_type", nullable = false, length = 16)
    val changeType: PaidCurrencyChangeType,

    val amount: Long,
    val balance: Long,

    @Column(name = "purchase_id", columnDefinition = "BIGINT UNSIGNED")
    val purchaseId: Long? = null,

    @Column(name = "user_item_id", columnDefinition = "BIGINT UNSIGNED")
    val userItemId: Long? = null,
) : CreatedDatetime()

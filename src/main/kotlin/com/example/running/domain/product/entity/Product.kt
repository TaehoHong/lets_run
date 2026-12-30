package com.example.running.domain.product.entity

import com.example.running.domain.common.entity.BaseDatetime
import jakarta.persistence.*
import java.time.Instant

@Entity
@Table(name = "product")
class Product(
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "id", nullable = false, columnDefinition = "BIGINT UNSIGNED")
    val id: Long = 0,

    @Column(name = "product_code", nullable = false, columnDefinition = "VARCHAR(100)")
    val productCode: String,

    @Column(name = "name", nullable = false, columnDefinition = "VARCHAR(128)")
    val name: String,

    @Column(name = "is_enabled", nullable = false, columnDefinition = "TINYINT(1)")
    val isEnabled: Boolean = false,

    @Column(name = "start_datetime", columnDefinition = "DATETIME(3)")
    val startDatetime: Instant? = null,

    @Column(name = "end_datetime", columnDefinition = "DATETIME(3)")
    val endDatetime: Instant? = null,

    @Column(name = "paid_currency_amount", columnDefinition = "INT UNSIGNED")
    val paidCurrencyAmount: Int? = null,
) : BaseDatetime()

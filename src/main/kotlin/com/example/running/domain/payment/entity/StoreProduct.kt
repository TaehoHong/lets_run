package com.example.running.domain.payment.entity

import com.example.running.domain.common.entity.BaseDatetime
import jakarta.persistence.*

@Entity
@Table(name = "store_product")
class StoreProduct(
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "id", nullable = false, columnDefinition = "BIGINT UNSIGNED")
    val id: Long = 0,

    @Column(name = "product_id", nullable = false, columnDefinition = "BIGINT UNSIGNED")
    val productId: Long,

    @Column(name = "platform_id", nullable = false, columnDefinition = "TINYINT UNSIGNED")
    val platformId: Int,

    @Column(name = "app_id", nullable = false, columnDefinition = "VARCHAR(255)")
    val appId: String,

    @Column(name = "store_sku", nullable = false, columnDefinition = "VARCHAR(255)")
    val storeSku: String,

    @Column(name = "is_enabled", nullable = false, columnDefinition = "TINYINT(1)")
    val isEnabled: Boolean = false
) : BaseDatetime()

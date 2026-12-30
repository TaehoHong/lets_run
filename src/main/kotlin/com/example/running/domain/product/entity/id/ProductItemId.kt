package com.example.running.domain.product.entity.id

import jakarta.persistence.*
import java.io.Serializable

@Embeddable
data class ProductItemId(
    @Column(name = "product_id", nullable = false, columnDefinition = "BIGINT UNSIGNED")
    val productId: Long,

    @Column(name = "item_id", nullable = false, columnDefinition = "BIGINT UNSIGNED")
    val itemId: Long
) : Serializable

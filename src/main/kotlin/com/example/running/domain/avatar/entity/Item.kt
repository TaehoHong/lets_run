package com.example.running.domain.avatar.entity

import com.example.running.domain.avatar.enums.ItemPurchaseMethod
import com.example.running.domain.common.entity.CreatedDatetime
import jakarta.persistence.*

@Entity
class Item(

    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "id", nullable = false, columnDefinition = "BIGINT UNSIGNED")
    val id: Long = 0,

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "item_type_id", nullable = false, columnDefinition = "TINYINT UNSIGNED", referencedColumnName = "id")
    val itemType: ItemType,

    @Column(name = "name", nullable = false, length = 128)
    val name: String,

    @Column(name = "unity_file_path", nullable = false, length = 64)
    val unityFilePath: String,

    @Column(name = "file_path", nullable = false, length = 255)
    val filePath: String,

    @Column(name = "point", nullable = false, columnDefinition = "INT UNSIGNED")
    val point: Int,

    @Column(name = "is_active", nullable = false, columnDefinition = "TINYINT(1)")
    val active: Boolean = true,

    @Enumerated(EnumType.STRING)
    @Column(name = "purchase_method", length = 24)
    val purchaseMethod: ItemPurchaseMethod? = null,

    @Column(name = "paid_currency_price", columnDefinition = "INT UNSIGNED")
    val paidCurrencyPrice: Int? = null,

    @Column(name = "is_free", nullable = false, columnDefinition = "TINYINT(1)")
    val isFree: Boolean = false,
): CreatedDatetime()
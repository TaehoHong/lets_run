package com.example.running.domain.product.entity

import com.example.running.domain.product.entity.id.ProductItemId
import jakarta.persistence.*

@Entity
@Table(name = "product_item")
class ProductItem(
    @EmbeddedId
    val id: ProductItemId
)

package com.example.running.domain.product.repository

import com.example.running.domain.product.entity.Product
import jakarta.persistence.LockModeType
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Lock
import org.springframework.data.jpa.repository.Query

interface ProductRepository: JpaRepository<Product, Long> {

    @Lock(LockModeType.PESSIMISTIC_READ)
    @Query("select pi.id.itemId from ProductItem pi where pi.id.productId = :productId order by pi.id.itemId")
    fun findItemIdsByProductId(productId: Long): List<Long>
}

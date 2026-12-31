package com.example.running.domain.payment.adapter

import com.example.running.domain.avatar.AvatarAssets
import com.example.running.domain.avatar.entity.QItem.Companion.item
import com.example.running.domain.avatar.enums.ItemPurchaseMethod
import com.example.running.domain.payment.config.StoreContext
import com.example.running.domain.payment.entity.QBillingPurchase.Companion.billingPurchase
import com.example.running.domain.payment.entity.QStorePlatform.Companion.storePlatform
import com.example.running.domain.payment.entity.QStoreProduct.Companion.storeProduct
import com.example.running.domain.payment.enums.PurchaseStatus
import com.example.running.domain.payment.enums.StorePlatformCode
import com.example.running.domain.payment.model.StoreProductMapping
import com.example.running.domain.payment.port.PaymentProductCatalog
import com.example.running.domain.payment.service.dto.AvailableStoreProductDto
import com.example.running.domain.product.entity.QProduct.Companion.product
import com.example.running.domain.product.entity.QProductItem
import com.example.running.domain.product.entity.QProductItem.Companion.productItem
import com.example.running.domain.product.repository.ProductRepository
import com.querydsl.core.group.GroupBy.groupBy
import com.querydsl.core.group.GroupBy.list
import com.querydsl.core.types.Projections
import com.querydsl.jpa.JPAExpressions
import com.querydsl.jpa.impl.JPAQueryFactory
import jakarta.persistence.LockModeType
import java.time.Instant
import org.springframework.stereotype.Repository

@Repository
class LocalPaymentProductCatalog(
    private val queryFactory: JPAQueryFactory,
    private val store: StoreContext,
    private val products: ProductRepository,
) : PaymentProductCatalog {
    override fun findItemIds(productId: Long) = products.findItemIdsByProductId(productId)

    override fun findAvailableProducts(platforms: Set<StorePlatformCode>): List<AvailableStoreProductDto> {
        if (platforms.isEmpty()) return emptyList()
        val now = Instant.now()
        val hiddenKeys = AvatarAssets.hiddenKeys
        val unavailable = if (hiddenKeys.isEmpty()) item.active.isFalse
            else item.active.isFalse.or(item.name.`in`(hiddenKeys))
        val nonCashItem = item.purchaseMethod.isNull.or(item.purchaseMethod.ne(ItemPurchaseMethod.CASH))
        val unavailableItem = JPAExpressions.selectOne().from(productItem)
            .join(item).on(item.id.eq(productItem.id.itemId))
            .where(productItem.id.productId.eq(product.id),
                unavailable.or(nonCashItem).or(product.paidCurrencyAmount.isNotNull))
        val included = QProductItem("included")
        return queryFactory.from(storeProduct)
            .join(storePlatform).on(storePlatform.id.eq(storeProduct.platformId))
            .join(product).on(product.id.eq(storeProduct.productId))
            .leftJoin(included).on(included.id.productId.eq(product.id))
            .where(
                storeProduct.appId.eq(store.appId), storePlatform.code.`in`(platforms),
                storeProduct.isEnabled.isTrue, product.isEnabled.isTrue,
                product.startDatetime.isNull.or(product.startDatetime.loe(now)),
                product.endDatetime.isNull.or(product.endDatetime.gt(now)),
                unavailableItem.notExists()
            )
            .orderBy(product.id.asc(), storeProduct.id.asc(), included.id.itemId.asc())
            .transform(
                groupBy(storeProduct.id).list(
                    Projections.constructor(
                        AvailableStoreProductDto::class.java,
                        storePlatform.code, storeProduct.storeSku, product.productCode, product.name,
                        list(included.id.itemId), product.paidCurrencyAmount
                    )
                )
            )
    }

    // 판매가 종료되어도 기존 구매 복원과 환불에는 같은 매핑을 사용한다.
    override fun findMapping(platform: StorePlatformCode, sku: String): StoreProductMapping? =
        queryFactory.select(Projections.constructor(
            StoreProductMapping::class.java, storeProduct.platformId, product.id, product.productCode, product.paidCurrencyAmount
        )).from(storeProduct)
            .join(storePlatform).on(storePlatform.id.eq(storeProduct.platformId))
            .join(product).on(product.id.eq(storeProduct.productId))
            .where(storePlatform.code.eq(platform), storeProduct.appId.eq(store.appId), storeProduct.storeSku.eq(sku))
            .setLockMode(LockModeType.PESSIMISTIC_READ)
            .fetchOne()

    override fun findOwnedProductCodes(userId: Long): List<String> {
        if (store.appId.isBlank()) return emptyList()
        return purchasesByUser(userId)
            .where(billingPurchase.status.eq(PurchaseStatus.GRANTED))
            .orderBy(product.productCode.asc())
            .fetch()
    }

    override fun wasPurchasedBy(userId: Long, productCode: String, at: Instant): Boolean =
        purchasesByUser(userId)
            .where(
                product.productCode.eq(productCode),
                billingPurchase.purchasedDatetime.loe(at),
                billingPurchase.grantedDatetime.isNotNull,
                billingPurchase.status.eq(PurchaseStatus.GRANTED).or(billingPurchase.revokedDatetime.gt(at))
            )
            .fetchFirst() != null

    private fun purchasesByUser(userId: Long) =
        queryFactory.selectDistinct(product.productCode)
            .from(billingPurchase)
            .join(storeProduct).on(
                storeProduct.platformId.eq(billingPurchase.platformId),
                storeProduct.appId.eq(billingPurchase.appId),
                storeProduct.storeSku.eq(billingPurchase.storeSku)
            )
            .join(product).on(product.id.eq(storeProduct.productId))
            .where(
                billingPurchase.userId.eq(userId),
                billingPurchase.appId.eq(store.appId), billingPurchase.paidCurrencyAmount.isNull,
                billingPurchase.environment.`in`(store.environments)
            )
}

package com.example.running.domain.payment.controller

import com.example.running.domain.common.enums.AuthorityType
import com.example.running.domain.payment.enums.ChangeSource
import com.example.running.domain.payment.enums.PurchaseStatus
import com.example.running.domain.payment.enums.StorePlatformCode
import com.example.running.domain.payment.exception.InvalidPurchaseException
import com.example.running.domain.payment.service.*
import com.example.running.domain.payment.service.dto.AvailableStoreProductDto
import com.example.running.domain.payment.service.dto.PaymentAccountDto
import com.example.running.domain.payment.service.dto.PaymentEntitlementsDto
import com.example.running.domain.payment.service.dto.PurchaseResultDto
import com.example.running.domain.payment.store.ApplePurchaseVerifier
import com.example.running.domain.payment.store.GooglePurchaseVerifier
import com.example.running.domain.payment.store.StoreVerifierRegistry
import com.example.running.exception.ControllerAdvice
import com.example.running.security.SecurityConfig
import com.example.running.security.filter.AuthenticationFilter
import com.example.running.security.service.CustomAccessDeniedHandler
import com.example.running.security.service.JwtAuthenticationEntryPoint
import com.example.running.security.service.TokenService
import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.module.kotlin.jacksonObjectMapper
import jakarta.servlet.Filter
import kotlin.test.assertFalse
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.Mockito.*
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.http.MediaType
import org.springframework.mock.web.MockServletContext
import org.springframework.test.context.support.TestPropertySourceUtils
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.*
import org.springframework.test.web.servlet.setup.DefaultMockMvcBuilder
import org.springframework.test.web.servlet.setup.MockMvcBuilders
import org.springframework.web.context.support.AnnotationConfigWebApplicationContext
import org.springframework.web.servlet.config.annotation.EnableWebMvc

class PaymentHttpTest {
    @Configuration
    @EnableWebMvc
    class Config {
        @Bean fun mapper(): ObjectMapper = jacksonObjectMapper()
        @Bean fun tokens(): TokenService = mock(TokenService::class.java)
        @Bean fun accounts(): PaymentAccountService = mock(PaymentAccountService::class.java)
        @Bean fun service(): PurchaseService = mock(PurchaseService::class.java)
        @Bean fun apple(): ApplePurchaseVerifier = mock(ApplePurchaseVerifier::class.java).also {
            `when`(it.platform).thenReturn(StorePlatformCode.APP_STORE)
            `when`(it.hasCredentials).thenReturn(true)
        }
        @Bean fun google(): GooglePurchaseVerifier = mock(GooglePurchaseVerifier::class.java).also {
            `when`(it.platform).thenReturn(StorePlatformCode.GOOGLE_PLAY)
            `when`(it.hasCredentials).thenReturn(true)
        }
        @Bean fun inbox(): PaymentWebhookInboxService = mock(PaymentWebhookInboxService::class.java)
    }

    private lateinit var context: AnnotationConfigWebApplicationContext
    private lateinit var mvc: MockMvc

    @BeforeEach
    fun setup() {
        context = AnnotationConfigWebApplicationContext().apply {
            servletContext = MockServletContext()
            TestPropertySourceUtils.addInlinedPropertiesToEnvironment(this,
                "token.expiration.access=3600", "token.expiration.refresh=7200")
            register(Config::class.java, SecurityConfig::class.java, AuthenticationFilter::class.java,
                JwtAuthenticationEntryPoint::class.java, CustomAccessDeniedHandler::class.java,
                PaymentController::class.java, PaymentNotificationController::class.java,
                StoreVerifierRegistry::class.java, PaymentNotificationService::class.java,
                PaymentExceptionHandler::class.java, ControllerAdvice::class.java)
            refresh()
        }
        val tokens = context.getBean(TokenService::class.java)
        `when`(tokens.getId("runner")).thenReturn("7")
        `when`(tokens.getEmail("runner")).thenReturn("runner@example.test")
        `when`(tokens.getAuthorityType("runner")).thenReturn(AuthorityType.USER)
        mvc = MockMvcBuilders.webAppContextSetup(context)
            .addFilters<DefaultMockMvcBuilder>(context.getBean("springSecurityFilterChain", Filter::class.java)).build()
    }

    @AfterEach
    fun cleanup() = context.close()

    @Test
    fun `member routes require authentication`() {
        mvc.perform(get("/api/v1/billing/entitlements")).andExpect(status().isUnauthorized)
        mvc.perform(get("/api/v1/billing/me")).andExpect(status().isUnauthorized)
        mvc.perform(post("/api/v1/billing/verify")).andExpect(status().isUnauthorized)
        verifyNoInteractions(context.getBean(PurchaseService::class.java), context.getBean(PaymentAccountService::class.java))
    }

    @Test
    fun `entitlements read requires no catalog or store verification`() {
        val accounts = context.getBean(PaymentAccountService::class.java)
        `when`(accounts.getEntitlements(7)).thenReturn(PaymentEntitlementsDto(listOf("SUPPORTER_PACK")))
        mvc.perform(get("/api/v1/billing/entitlements").header("Authorization", "Bearer runner"))
            .andExpect(status().isOk)
            .andExpect(header().string("Cache-Control", "no-store"))
            .andExpect(content().json("""{"isAdFree":true,"ownedProductCodes":["SUPPORTER_PACK"]}""", true))
        verify(accounts, never()).getOrCreateAccount(anyLong())
        verifyNoInteractions(context.getBean(PurchaseService::class.java))
    }

    @Test
    fun `member responses expose store products and payment results without ledger fields`() {
        val platform = StorePlatformCode.GOOGLE_PLAY
        val accounts = context.getBean(PaymentAccountService::class.java)
        `when`(accounts.getOrCreateAccount(7)).thenReturn(
            PaymentAccountDto(
                "account", listOf(AvailableStoreProductDto(platform, "sku", "bundle", "테스트", listOf(1L, 2L))),
                listOf("owned")
            )
        )
        mvc.perform(get("/api/v1/billing/me").header("Authorization", "Bearer runner"))
            .andExpect(status().isOk)
            .andExpect(header().string("Cache-Control", "no-store"))
            .andExpect(content().json("""
                {"accountUuid":"account","products":[{"platform":"GOOGLE_PLAY","storeSku":"sku","productCode":"bundle",
                 "name":"테스트","itemIds":[1,2],"paidCurrencyAmount":null}],
                 "ownedProductCodes":["owned"],"isAdFree":false}
            """, true))

        val service = context.getBean(PurchaseService::class.java)
        val result = PurchaseResultDto("bundle", PurchaseStatus.GRANTED)
        `when`(service.verifyAndRecord(7, platform, "proof", "sku", ChangeSource.PURCHASE))
            .thenReturn(PurchaseLedgerService.PurchaseReceipt(1, result, 2, 0, false))
        mvc.perform(post("/api/v1/billing/verify").header("Authorization", "Bearer runner")
            .contentType(MediaType.APPLICATION_JSON)
            .content("""{"platform":"GOOGLE_PLAY","storeSku":"sku","proof":"proof"}"""))
            .andExpect(status().isOk)
            .andExpect(content().json("""{"productCode":"bundle","status":"GRANTED","isConsumable":false}""", true))
    }

    @Test
    fun `verification uses login and hides proofs in errors`() {
        val service = context.getBean(PurchaseService::class.java)
        `when`(service.verifyAndRecord(7, StorePlatformCode.GOOGLE_PLAY, "secret", "sku", ChangeSource.RESTORE))
            .thenThrow(IllegalStateException("secret"))
        val response = mvc.perform(post("/api/v1/billing/verify").header("Authorization", "Bearer runner")
            .contentType(MediaType.APPLICATION_JSON)
            .content("""{"platform":"GOOGLE_PLAY","storeSku":"sku","proof":"secret","restore":true,"userId":9}"""))
            .andExpect(status().isServiceUnavailable).andReturn().response
        assertFalse(response.contentAsString.contains("secret"))
        verify(service).verifyAndRecord(7, StorePlatformCode.GOOGLE_PLAY, "secret", "sku", ChangeSource.RESTORE)
    }

    @Test
    fun `store authentication is required before accepting notifications`() {
        val apple = context.getBean(ApplePurchaseVerifier::class.java)
        `when`(apple.verifyNotification(null, jacksonObjectMapper().createObjectNode().put("signedPayload", "invalid"))).thenThrow(InvalidPurchaseException())
        mvc.perform(post("/api/v1/billing/notifications/apple").contentType(MediaType.APPLICATION_JSON)
            .content("""{"signedPayload":"invalid"}""")).andExpect(status().isBadRequest)
        val google = context.getBean(GooglePurchaseVerifier::class.java)
        `when`(google.verifyNotification("Bearer store", jacksonObjectMapper().readTree("{}")))
            .thenThrow(InvalidPurchaseException())
        mvc.perform(post("/api/v1/billing/notifications/google").header("Authorization", "Bearer store")
            .contentType(MediaType.APPLICATION_JSON).content("{}")).andExpect(status().isBadRequest)
        verifyNoInteractions(context.getBean(PaymentWebhookInboxService::class.java), context.getBean(TokenService::class.java))
    }
}

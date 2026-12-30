package com.example.running.domain.avatar.controller

import com.example.running.domain.avatar.controller.dto.ItemCatalogProgressResponse
import com.example.running.domain.avatar.controller.dto.ItemCatalogTypeProgressResponse
import com.example.running.domain.avatar.controller.dto.ItemOwnership
import com.example.running.domain.avatar.controller.dto.ItemSearchRequest
import com.example.running.domain.avatar.controller.dto.ItemSort
import com.example.running.domain.avatar.controller.dto.ItemTier
import com.example.running.domain.avatar.controller.dto.ItemTypeResponse
import com.example.running.domain.avatar.controller.dto.SortDirection
import com.example.running.domain.app.service.AppVersionService
import com.example.running.domain.avatar.service.AvatarService
import com.example.running.domain.avatar.service.AvatarUserItemService
import com.example.running.domain.avatar.service.ItemService
import com.example.running.domain.avatar.service.dto.ItemDto
import com.example.running.domain.avatar.service.dto.ItemTypeDto
import com.example.running.domain.common.dto.CursorResult
import com.example.running.domain.common.enums.AuthorityType
import com.example.running.exception.ControllerAdvice
import com.example.running.security.SecurityConfig
import com.example.running.security.filter.AuthenticationFilter
import com.example.running.security.service.CustomAccessDeniedHandler
import com.example.running.security.service.JwtAuthenticationEntryPoint
import com.example.running.security.service.TokenService
import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.module.kotlin.jacksonObjectMapper
import jakarta.servlet.Filter
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.ArgumentMatchers.any
import org.mockito.ArgumentMatchers.eq
import org.mockito.Mockito.doAnswer
import org.mockito.Mockito.mock
import org.mockito.Mockito.verifyNoInteractions
import org.mockito.Mockito.`when`
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.mock.web.MockServletContext
import org.springframework.test.context.support.TestPropertySourceUtils
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import org.springframework.test.web.servlet.setup.DefaultMockMvcBuilder
import org.springframework.test.web.servlet.setup.MockMvcBuilders
import org.springframework.web.context.support.AnnotationConfigWebApplicationContext
import org.springframework.web.servlet.config.annotation.EnableWebMvc

class ItemCatalogHttpTest {
    @Configuration
    @EnableWebMvc
    class TestConfiguration {
        @Bean fun mapper(): ObjectMapper = jacksonObjectMapper()
        @Bean fun items(): ItemService = mock(ItemService::class.java)
        @Bean fun avatars(): AvatarService = mock(AvatarService::class.java)
        @Bean fun equipped(): AvatarUserItemService = mock(AvatarUserItemService::class.java)
        @Bean fun versions(): AppVersionService = mock(AppVersionService::class.java)
        @Bean fun tokens(): TokenService = mock(TokenService::class.java)
    }

    private lateinit var context: AnnotationConfigWebApplicationContext
    private lateinit var mvc: MockMvc
    private lateinit var items: ItemService

    @BeforeEach
    fun setup() {
        context = AnnotationConfigWebApplicationContext().apply {
            servletContext = MockServletContext()
            TestPropertySourceUtils.addInlinedPropertiesToEnvironment(
                this, "token.expiration.access=3600", "token.expiration.refresh=7200",
            )
            register(
                TestConfiguration::class.java, SecurityConfig::class.java, AuthenticationFilter::class.java,
                JwtAuthenticationEntryPoint::class.java, CustomAccessDeniedHandler::class.java,
                ItemController::class.java, ItemCatalogController::class.java, ControllerAdvice::class.java,
                AvatarController::class.java,
            )
            refresh()
        }
        items = context.getBean(ItemService::class.java)
        val tokens = context.getBean(TokenService::class.java)
        `when`(tokens.verify("Bearer runner")).thenReturn(true)
        `when`(tokens.getId("runner")).thenReturn("7")
        `when`(tokens.getEmail("runner")).thenReturn("runner@example.test")
        `when`(tokens.getAuthorityType("runner")).thenReturn(AuthorityType.USER)
        mvc = MockMvcBuilders.webAppContextSetup(context)
            .addFilters<DefaultMockMvcBuilder>(context.getBean("springSecurityFilterChain", Filter::class.java))
            .build()
    }

    @AfterEach
    fun cleanup() = context.close()

    @Test
    fun `only signed in callers reach the expiry version check`() {
        val path = "/api/v1/avatars/42/replace-expired"
        mvc.perform(post(path)).andExpect(status().isUnauthorized)
        mvc.perform(post(path).header("Authorization", "Bearer runner"))
            .andExpect(status().`is`(426)).andExpect(jsonPath("$.code").value("APP_UPDATE_REQUIRED"))
    }

    @Test
    fun `anonymous callers cannot read any of the three endpoints`() {
        mvc.perform(get("/api/v1/items")).andExpect(status().isUnauthorized)
        mvc.perform(get("/api/v1/item-catalog/items")).andExpect(status().isUnauthorized)
        mvc.perform(get("/api/v1/item-catalog/progress")).andExpect(status().isUnauthorized)
        verifyNoInteractions(items)
    }

    @Test
    fun `catalog filter parameters bind and response keeps resource key and numeric cursor`() {
        doAnswer { call ->
            val request = call.getArgument<ItemSearchRequest>(1)
            assertEquals("ja", request.language)
            assertEquals(1.toShort(), request.itemTypeId)
            assertEquals(ItemOwnership.OWNED, request.ownership)
            assertEquals(ItemTier.RARE, request.tier)
            assertEquals(ItemSort.PRICE, request.sort)
            assertEquals(SortDirection.DESC, request.direction)
            assertEquals(2, request.size)
            assertEquals(9L, request.cursor)
            CursorResult(
                listOf(
                    ItemDto(
                        id = 20, itemTypeDto = ItemTypeDto(1, "HAIR"), name = "resource-20",
                        filePath = "items/Hair/", unityFilePath = "Assets/05.Resource/Hair/",
                        point = 500, isOwnedByUser = true, displayName = "アクセサリー", description = "説明",
                        tier = ItemTier.RARE, catalogNumber = "HR10", isFree = false,
                    ),
                ),
                20,
                true,
            )
        }.`when`(items).getCatalogItemPage(eq(7L), any(ItemSearchRequest::class.java) ?: ItemSearchRequest())

        mvc.perform(get("/api/v1/item-catalog/items").header("Authorization", "Bearer runner")
            .param("language", "ja").param("itemTypeId", "1").param("ownership", "OWNED").param("tier", "RARE")
            .param("sort", "PRICE").param("direction", "DESC").param("size", "2").param("cursor", "9"))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.content[0].name").value("resource-20"))
            .andExpect(jsonPath("$.content[0].displayName").value("アクセサリー"))
            .andExpect(jsonPath("$.content[0].description").value("説明"))
            .andExpect(jsonPath("$.content[0].tier").value("RARE"))
            .andExpect(jsonPath("$.content[0].catalogNumber").value("HR10"))
            .andExpect(jsonPath("$.content[0].isOwned").value(true))
            .andExpect(jsonPath("$.content[0].isFree").value(false))
            .andExpect(jsonPath("$.content[0].point").value(500))
            .andExpect(jsonPath("$.content[0].itemType.id").value(1))
            .andExpect(jsonPath("$.content[0].itemType.catalogCode").doesNotHaveJsonPath())
            .andExpect(jsonPath("$.content[0].catalogNo").doesNotHaveJsonPath())
            .andExpect(jsonPath("$.content[0].grade").doesNotHaveJsonPath())
            .andExpect(jsonPath("$.cursor").value(20))
            .andExpect(jsonPath("$.hasNext").value(true))
    }

    @Test
    fun `legacy list request uses approved defaults and returns a terminal empty page`() {
        doAnswer { call ->
            val request = call.getArgument<ItemSearchRequest>(1)
            assertEquals(true, request.excludeMyItems)
            assertEquals(2.toShort(), request.itemType)
            assertEquals(null, request.language)
            assertEquals(null, request.ownership)
            assertEquals(30, request.size)
            assertEquals(ItemSort.DEFAULT, request.sort)
            assertEquals(SortDirection.ASC, request.direction)
            CursorResult<ItemDto>(emptyList(), null, false)
        }.`when`(items).getDressingItemPage(eq(7L), any(ItemSearchRequest::class.java) ?: ItemSearchRequest())

        mvc.perform(get("/api/v1/items").header("Authorization", "Bearer runner").param("excludeMyItems", "true").param("itemType", "2"))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.content").isEmpty)
            .andExpect(jsonPath("$.cursor").hasJsonPath())
            .andExpect(jsonPath("$.cursor").value(org.hamcrest.Matchers.nullValue()))
            .andExpect(jsonPath("$.hasNext").value(false))
    }

    @Test
    fun `progress is read for the authenticated account with per-type counts`() {
        `when`(items.getCatalogProgress(7)).thenReturn(
            ItemCatalogProgressResponse(
                totalCount = 14, ownedCount = 4,
                byItemType = listOf(
                    ItemCatalogTypeProgressResponse(ItemTypeResponse(1, "HAIR"), 10, 3),
                    ItemCatalogTypeProgressResponse(ItemTypeResponse(2, "CLOTH"), 4, 1),
                ),
            ),
        )

        mvc.perform(get("/api/v1/item-catalog/progress").header("Authorization", "Bearer runner").param("userId", "8"))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.totalCount").value(14))
            .andExpect(jsonPath("$.ownedCount").value(4))
            .andExpect(jsonPath("$.byItemType[0].itemType.name").value("HAIR"))
            .andExpect(jsonPath("$.byItemType[0].totalCount").value(10))
            .andExpect(jsonPath("$.byItemType[0].ownedCount").value(3))
            .andExpect(jsonPath("$.byItemType[1].itemType.name").value("CLOTH"))
            .andExpect(jsonPath("$.byItemType[1].totalCount").value(4))
            .andExpect(jsonPath("$.byItemType[1].ownedCount").value(1))
    }
}

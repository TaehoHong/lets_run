package com.example.running.domain.avatar.controller

import com.example.running.domain.app.entity.AppVersion
import com.example.running.domain.app.entity.Platform
import com.example.running.domain.app.repository.AppVersionRepository
import com.example.running.domain.app.service.AppVersionService
import com.example.running.domain.avatar.service.ItemPurchaseService
import com.example.running.domain.avatar.entity.Avatar
import com.example.running.domain.avatar.repository.AvatarRepository
import com.example.running.domain.avatar.service.AvatarService
import com.example.running.domain.avatar.service.AvatarUserItemService
import com.example.running.domain.avatar.service.ItemService
import com.example.running.domain.user.entity.User
import com.example.running.exception.ControllerAdvice
import com.example.running.security.vo.AuthenticationVo
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.util.Optional
import org.mockito.Mockito.verifyNoInteractions
import org.mockito.Mockito.mock
import org.mockito.Mockito.`when`
import org.springframework.dao.DataAccessResourceFailureException
import org.springframework.http.MediaType
import org.springframework.security.authentication.TestingAuthenticationToken
import org.springframework.security.core.context.SecurityContextHolder
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import org.springframework.test.web.servlet.setup.MockMvcBuilders

class AvatarEquipmentHttpTest {
    private val avatars = mock(AvatarRepository::class.java)
    private val items = mock(AvatarUserItemService::class.java)
    private val service = AvatarService(avatars, items, mock(ItemService::class.java))
    private val versions = mock(AppVersionRepository::class.java)
    private val versionService = AppVersionService(versions)
    private val purchases = mock(ItemPurchaseService::class.java)
    private val mvc = MockMvcBuilders.standaloneSetup(
        AvatarController(service, items, versionService), UserItemController(purchases, versionService)
    )
        .setControllerAdvice(ControllerAdvice()).build()

    @BeforeEach
    fun setup() {
        SecurityContextHolder.getContext().authentication = TestingAuthenticationToken("runner", null).apply {
            details = AuthenticationVo(7L)
        }
        `when`(versions.findByPlatformAndIsEnabledTrue(Platform.ANDROID))
            .thenReturn(Optional.of(AppVersion(platform = Platform.ANDROID, minimumVersion = "1.17.0")))
        val mine = Avatar(42, User(7), false, 0, "#8B4513")
        `when`(avatars.findByUserIdAndId(7, 42)).thenReturn(mine)
        `when`(avatars.findByUserIdAndIsMain(7, true)).thenReturn(Avatar(88, User(7), true, 0))
        `when`(avatars.findByUserIdAndIsMain(42, true)).thenReturn(Avatar(55, User(42), true, 0))
    }

    @Test
    fun `unsupported or absent version cannot change equipment`() {
        listOf(null, "1.16.9", "bad", "1.17", "1.17.0-beta", "99999999999.0.0").forEach { version ->
            val request = put("/api/v1/avatars/42").contentType(MediaType.APPLICATION_JSON)
                .content("""{"itemIds":[]}""").header("X-App-Platform", "ANDROID")
            if (version != null) request.header("X-App-Version", version)
            mvc.perform(request).andExpect(status().`is`(426))
                .andExpect(jsonPath("$.code").value("APP_UPDATE_REQUIRED"))
        }
    }

    @Test
    fun `every item write requires version headers but reading the main avatar does not`() {
        val avatar = "/api/v1/avatars/42"
        val body = """{"itemIds":[31]}"""
        listOf(
            post("/api/v1/user-items").content(body), put(avatar).content(body),
            post("$avatar/items").content(body), put("$avatar/hair-color").content("#112233"),
            post("$avatar/replace-expired"), delete("$avatar/items/31"), delete("$avatar/items")
        ).forEach {
            mvc.perform(it.contentType(MediaType.APPLICATION_JSON)).andExpect(status().`is`(426))
                .andExpect(jsonPath("$.message").isNotEmpty)
        }
        verifyNoInteractions(avatars, items, purchases, versions)
        mvc.perform(get("/api/v1/avatars/main")).andExpect(status().isOk)
    }

    @Test
    fun `purchase rejects an unsupported platform or a stale version before billing`() {
        listOf("WEB" to "1.17.0", "ANDROID" to "1.9.9").forEach { (platform, version) ->
            mvc.perform(post("/api/v1/user-items").contentType(MediaType.APPLICATION_JSON)
                .header("X-App-Platform", platform).header("X-App-Version", version)
                .content("""{"itemIds":[31]}""")).andExpect(status().`is`(426))
        }
        verifyNoInteractions(purchases)
    }

    @Test
    fun `version lookup failure stops the charge and allows a retry`() {
        `when`(versions.findByPlatformAndIsEnabledTrue(Platform.IOS))
            .thenThrow(DataAccessResourceFailureException("unavailable"))
        mvc.perform(post("/api/v1/user-items").contentType(MediaType.APPLICATION_JSON)
            .header("X-App-Platform", "IOS").header("X-App-Version", "1.17.0")
            .content("""{"itemIds":[31]}""")).andExpect(status().isServiceUnavailable)
            .andExpect(jsonPath("$.code").value("APP_VERSION_CHECK_FAILED"))
        verifyNoInteractions(purchases)
    }

    @AfterEach
    fun clear() = SecurityContextHolder.clearContext()

    @Test
    fun `full replacement returns the signed in runner and applies the selected dye`() {
        mvc.perform(put("/api/v1/avatars/42").contentType(MediaType.APPLICATION_JSON)
            .header("X-App-Platform", "ANDROID").header("X-App-Version", "1.17.0")
            .content("""{"itemIds":[],"hairColor":"#AABBCC"}"""))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.hairColor").value("#AABBCC"))
            .andExpect(jsonPath("$.id").value(42))
            .andExpect(jsonPath("$.userId").value(7))
    }

    @Test
    fun `partial change without dye preserves the signed in runner's color`() {
        mvc.perform(post("/api/v1/avatars/42/items").contentType(MediaType.APPLICATION_JSON)
            .header("X-App-Platform", "ANDROID").header("X-App-Version", "1.17.0")
            .content("""{"itemIds":[31]}"""))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.userId").value(7))
            .andExpect(jsonPath("$.hairColor").value("#8B4513"))
    }

    @Test
    fun `invalid dye is rejected on full replacement`() {
        mvc.perform(put("/api/v1/avatars/42").contentType(MediaType.APPLICATION_JSON)
            .header("X-App-Platform", "ANDROID").header("X-App-Version", "1.17.0")
            .content("""{"itemIds":[],"hairColor":"green"}"""))
            .andExpect(status().isBadRequest)
    }

    @Test
    fun `the runner cannot equip a different avatar`() {
        mvc.perform(put("/api/v1/avatars/55").contentType(MediaType.APPLICATION_JSON)
            .header("X-App-Platform", "ANDROID").header("X-App-Version", "1.17.0")
            .content("""{"itemIds":[]}"""))
            .andExpect(status().isNotFound)
    }
}

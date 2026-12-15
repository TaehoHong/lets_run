package com.example.running.domain.avatar.controller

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
import org.mockito.Mockito.mock
import org.mockito.Mockito.`when`
import org.springframework.http.MediaType
import org.springframework.security.authentication.TestingAuthenticationToken
import org.springframework.security.core.context.SecurityContextHolder
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import org.springframework.test.web.servlet.setup.MockMvcBuilders
import java.util.Optional

class AvatarEquipmentHttpTest {
    private val avatars = mock(AvatarRepository::class.java)
    private val items = mock(AvatarUserItemService::class.java)
    private val service = AvatarService(avatars, items, mock(ItemService::class.java))
    private val mvc = MockMvcBuilders.standaloneSetup(AvatarController(service, items))
        .setControllerAdvice(ControllerAdvice()).build()

    @BeforeEach
    fun setup() {
        SecurityContextHolder.getContext().authentication = TestingAuthenticationToken("runner", null).apply {
            details = AuthenticationVo(7L)
        }
        val mine = Avatar(42, User(7), true, 0, "#8B4513")
        `when`(avatars.existsByUserIdAndId(7, 42)).thenReturn(true)
        `when`(avatars.findById(42)).thenReturn(Optional.of(mine))
        `when`(avatars.findByUserIdAndIsMain(7, true)).thenReturn(mine)
        `when`(avatars.findByUserIdAndIsMain(42, true)).thenReturn(Avatar(55, User(42), true, 0))
    }

    @AfterEach
    fun clear() = SecurityContextHolder.clearContext()

    @Test
    fun `full replacement returns the signed in runner and applies the selected dye`() {
        mvc.perform(put("/api/v1/avatars/42").contentType(MediaType.APPLICATION_JSON)
            .content("""{"itemIds":[],"hairColor":"#AABBCC"}"""))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.hairColor").value("#AABBCC"))
            .andExpect(jsonPath("$.id").value(42))
            .andExpect(jsonPath("$.userId").value(7))
    }

    @Test
    fun `partial change without dye preserves the signed in runner's color`() {
        mvc.perform(post("/api/v1/avatars/42/items").contentType(MediaType.APPLICATION_JSON)
            .content("""{"itemIds":[31]}"""))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.userId").value(7))
            .andExpect(jsonPath("$.hairColor").value("#8B4513"))
    }

    @Test
    fun `invalid dye is rejected on full replacement`() {
        mvc.perform(put("/api/v1/avatars/42").contentType(MediaType.APPLICATION_JSON)
            .content("""{"itemIds":[],"hairColor":"green"}"""))
            .andExpect(status().isBadRequest)
    }

    @Test
    fun `the runner cannot equip a different avatar`() {
        mvc.perform(put("/api/v1/avatars/55").contentType(MediaType.APPLICATION_JSON)
            .content("""{"itemIds":[]}"""))
            .andExpect(status().isNotFound)
    }
}

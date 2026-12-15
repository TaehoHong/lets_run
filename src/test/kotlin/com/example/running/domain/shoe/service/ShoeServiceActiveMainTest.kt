package com.example.running.domain.shoe.service

import com.example.running.domain.shoe.controller.ShoeController
import com.example.running.domain.shoe.entity.Shoe
import com.example.running.domain.shoe.repository.ShoeRepository
import com.example.running.domain.shoe.service.dto.ShoeCreationDto
import com.example.running.domain.shoe.service.dto.ShoePatchDto
import com.example.running.domain.user.entity.User
import com.example.running.domain.user.service.UserConfigurationService
import com.example.running.exception.ApiException
import com.example.running.security.vo.AuthenticationVo
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.mockito.Mockito.*
import org.springframework.security.authentication.TestingAuthenticationToken
import org.springframework.security.core.context.SecurityContextHolder
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.*
import org.springframework.test.web.servlet.setup.MockMvcBuilders
import java.util.Optional

class ShoeServiceActiveMainTest {
    private val repository = mock(ShoeRepository::class.java)
    private val service = ShoeService(repository, mock(UserConfigurationService::class.java))
    private val shoe = Shoe(id = 11, user = User(7), brand = "test", model = "test", targetDistance = null, isMain = true)

    @AfterEach
    fun clearAuth() = SecurityContextHolder.clearContext()

    @Test
    fun `adding a second representative replaces the first and a regular shoe preserves it`() {
        val shoes = mutableListOf(shoe)
        `when`(repository.updateIsMainByUserId(7, false)).thenAnswer {
            shoes.forEach { it.isMain = false }
            shoes.size.toLong()
        }
        `when`(repository.save(any(Shoe::class.java))).thenAnswer { call ->
            call.getArgument<Shoe>(0).also { shoes.add(it) }
        }

        service.save(ShoeCreationDto(7, "test", "second", isMain = true))
        service.save(ShoeCreationDto(7, "test", "third", isMain = false))

        assertEquals(listOf("second"), shoes.filter { it.isMain }.map { it.model })
    }

    @Test
    fun `shoe pages are opt in and older requests still see the full list`() {
        val rows = listOf(Shoe(13), Shoe(12), Shoe(11))
        `when`(repository.findAll(7, true, null, null)).thenReturn(rows)
        `when`(repository.findAll(7, true, null, 3)).thenReturn(rows)
        `when`(repository.findAll(7, true, 12, 3)).thenReturn(listOf(Shoe(11)))
        SecurityContextHolder.getContext().authentication = TestingAuthenticationToken("runner", null).apply {
            details = AuthenticationVo(7)
        }
        val mvc = MockMvcBuilders.standaloneSetup(ShoeController(service)).build()
        mvc.perform(get("/api/v1/shoes?size=2&isEnabled=true"))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.content.length()").value(3))
            .andExpect(jsonPath("$.hasNext").value(false))
        mvc.perform(get("/api/v1/shoes?size=2&isEnabled=true&paged=true"))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.content.length()").value(2))
            .andExpect(jsonPath("$.cursor").value(12))
            .andExpect(jsonPath("$.hasNext").value(true))
        mvc.perform(get("/api/v1/shoes?size=2&isEnabled=true&paged=true&cursor=12"))
            .andExpect(jsonPath("$.content[0].id").value(11))
            .andExpect(jsonPath("$.hasNext").value(false))
    }

    @Test
    fun `storing and deleting main shoe clears main and enabling does not restore it`() {
        `when`(repository.findById(11)).thenReturn(Optional.of(shoe))
        `when`(repository.save(shoe)).thenReturn(shoe)
        assertFalse(service.patch(7, 11, ShoePatchDto(isEnabled = false)).isMain)
        assertFalse(service.patch(7, 11, ShoePatchDto(isEnabled = true)).isMain)
        shoe.isMain = true
        assertFalse(service.patch(7, 11, ShoePatchDto(isDeleted = true)).isMain)
    }

    @Test
    fun `brand-only patch keeps active main shoe selected`() {
        `when`(repository.findById(11)).thenReturn(Optional.of(shoe))
        `when`(repository.save(shoe)).thenReturn(shoe)
        assertTrue(service.patch(7, 11, ShoePatchDto(brand = "changed")).isMain)
    }

    @Test
    fun `invalid representative request does not clear the existing main shoe`() {
        `when`(repository.findById(11)).thenReturn(Optional.of(shoe))
        assertThrows(ApiException::class.java) { service.updateToMain(8, 11) }
        assertTrue(shoe.isMain)
        verify(repository, never()).updateIsMainByUserId(8, false)
        shoe.isEnabled = false
        assertThrows(ApiException::class.java) { service.updateToMain(7, 11) }
        verify(repository, never()).updateIsMainByUserId(7, false)
        `when`(repository.findById(99)).thenReturn(Optional.empty())
        assertThrows(ApiException::class.java) { service.updateToMain(7, 99) }
        verify(repository, never()).updateIsMainByUserId(7, false)
    }
}

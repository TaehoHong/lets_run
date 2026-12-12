package com.example.running.domain.inquiry.controller

import com.example.running.domain.inquiry.repository.InquiryRepository
import com.example.running.domain.inquiry.service.InquiryService
import com.example.running.exception.ControllerAdvice
import com.example.running.security.vo.AuthenticationVo
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.mockito.Mockito.*
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken
import org.springframework.security.core.context.SecurityContextHolder
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.*
import org.springframework.test.web.servlet.setup.MockMvcBuilders

class InquiryHttpTest {
    private val repository = mock(InquiryRepository::class.java)
    private val mvc = MockMvcBuilders.standaloneSetup(InquiryController(InquiryService(repository)))
        .setControllerAdvice(ControllerAdvice()).build()

    @AfterEach
    fun cleanup() = SecurityContextHolder.clearContext()

    private fun submit(title: String, email: String) = run {
        SecurityContextHolder.getContext().authentication =
            UsernamePasswordAuthenticationToken("test-user", null).apply { details = AuthenticationVo(7) }
        mvc.perform(post("/api/v1/inquiries").contentType("application/json")
            .content("""{"type":"GENERAL","title":"$title","content":"test","replyEmail":"$email"}"""))
    }

    private val domain = "a".repeat(62) + "." + "b".repeat(62) + "." + "c".repeat(60) + ".com"

    @Test
    fun `254 character title and email are accepted`() {
        submit("가".repeat(254), "x".repeat(63) + "@$domain")
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.trackingNo").isString)
    }

    @Test
    fun `255 character title is rejected before writing`() {
        submit("가".repeat(255), "email@example.test")
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.extra.title").isString)
        verifyNoInteractions(repository)
    }

    @Test
    fun `255 character reply email is rejected before writing`() {
        submit("test", "x".repeat(64) + "@$domain")
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.extra.replyEmail").isString)
        verifyNoInteractions(repository)
    }
}

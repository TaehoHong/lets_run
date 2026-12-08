package com.example.running.domain.term.controller

import com.example.running.domain.term.entity.Term
import com.example.running.domain.term.entity.TermType
import com.example.running.domain.term.repository.TermRepository
import com.example.running.domain.term.service.TermService
import com.example.running.domain.user.controller.UserAgreementController
import com.example.running.domain.user.entity.User
import com.example.running.domain.user.entity.UserAgreement
import com.example.running.domain.user.repository.UserAgreementRepository
import com.example.running.domain.user.service.UserAgreementService
import com.example.running.exception.ControllerAdvice
import com.example.running.security.vo.AuthenticationVo
import com.fasterxml.jackson.module.kotlin.jacksonObjectMapper
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.mockito.Mockito.mock
import org.mockito.Mockito.`when`
import org.springframework.http.MediaType
import org.springframework.http.converter.json.MappingJackson2HttpMessageConverter
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken
import org.springframework.security.core.context.SecurityContextHolder
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.*
import org.springframework.test.web.servlet.setup.MockMvcBuilders

class TermAgreementHttpTest {
    private val assignments = mock(UserAgreementRepository::class.java)
    private val catalog = mock(TermRepository::class.java)
    private val service = UserAgreementService(assignments, TermService(catalog))
    private val mapper = jacksonObjectMapper()
    private val mvc = MockMvcBuilders.standaloneSetup(TermController(TermService(catalog), service), UserAgreementController(service))
        .setControllerAdvice(ControllerAdvice())
        .setMessageConverters(MappingJackson2HttpMessageConverter(mapper))
        .build()

    @AfterEach
    fun cleanup() = SecurityContextHolder.clearContext()

    @Test
    fun `consent shows assigned active terms and preserves the full catalog for settings`() {
        val current = agreement(3)
        val disabled = agreement(4, enabled = false)
        val other = agreement(5, userId = 8)
        assign(7, current, disabled)
        assign(8, other)
        `when`(catalog.findAll()).thenReturn(listOf(current.term, disabled.term, other.term))

        authenticate(7)
        val snapshot = snapshot()
        mvc.perform(get("/api/v1/terms").param("catalog", "true"))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.terms.length()").value(3))
            .andExpect(jsonPath("$.terms[0].id").value(3))
            .andExpect(jsonPath("$.terms[1].id").value(4))
            .andExpect(jsonPath("$.terms[2].id").value(5))
            .andExpect(jsonPath("$.terms[0].isAgreed").doesNotExist())
            .andExpect(jsonPath("$.snapshot").doesNotExist())
        mvc.perform(get("/api/v1/terms"))
            .andExpect(jsonPath("$.terms.length()").value(1))
            .andExpect(jsonPath("$.terms[0].id").value(3))
        authenticate(8)
        mvc.perform(get("/api/v1/terms"))
            .andExpect(jsonPath("$.terms.length()").value(1))
            .andExpect(jsonPath("$.terms[0].id").value(5))
        assertNotEquals(snapshot, snapshot())
    }

    @Test
    fun `same ID with changed document or another user snapshot cannot record consent`() {
        val original = agreement(3)
        assign(7, original)
        authenticate(7)
        val viewed = snapshot()

        val changed = agreement(3, version = "2")
        assign(7, changed)
        submit("[{\"termId\":3,\"isAgreed\":true}]", viewed)
            .andExpect(status().isConflict).andExpect(jsonPath("$.code").value("TERM_AGREEMENT_CHANGED"))
        assertFalse(changed.isAgreed)

        val other = agreement(3, userId = 8)
        assign(8, other)
        authenticate(8)
        submit("[{\"termId\":3,\"isAgreed\":true}]", viewed).andExpect(status().isConflict)
        assertFalse(other.isAgreed)
    }

    @Test
    fun `missing foreign duplicate malformed and declined required targets leave all consent untouched`() {
        val required = agreement(3)
        val optional = agreement(4, required = false, type = TermType.LOCATION)
        assign(7, required, optional)
        authenticate(7)
        val first = """{"termId":3,"isAgreed":true}"""
        val second = """{"termId":4,"isAgreed":false}"""
        submit("[]").andExpect(status().isConflict)
        submit("[$first]").andExpect(status().isConflict)
        submit("[$first,$second,{\"termId\":9,\"isAgreed\":true}]").andExpect(status().isConflict)
        submit("[$first,$first,$second]").andExpect(status().isBadRequest)
        submit("""[{"termId":3.2,"isAgreed":true},$second]""").andExpect(status().isBadRequest)
        submit("""[{"termId":3,"isAgreed":"true"},$second]""").andExpect(status().isBadRequest)
        submit("""[{"termId":3,"isAgreed":false},$second]""").andExpect(status().isBadRequest)
        submit("""[{"termId":3},$second]""").andExpect(status().isBadRequest)
        submit("[null,$second]").andExpect(status().isBadRequest)
        assertFalse(required.isAgreed)
        assertFalse(optional.isAgreed)
    }

    @Test
    fun `exact selection supports legacy payload and snapshot retry without rewriting consent time`() {
        val required = agreement(3)
        val optional = agreement(4, required = false, type = TermType.LOCATION)
        assign(7, required, optional)
        authenticate(7)
        val viewed = snapshot()
        val decisions = """[{"termId":4,"isAgreed":false},{"termId":3,"isAgreed":true}]"""
        submit(decisions).andExpect(status().isOk)
        assertTrue(required.isAgreed)
        assertFalse(optional.isAgreed)
        val originalTime = required.agreedDatetime

        submit(decisions, viewed).andExpect(status().isOk)
        assertEquals(originalTime, required.agreedDatetime)
    }

    @Test
    fun `retry cannot clear persisted optional consent and latest GET exposes its state`() {
        val required = agreement(3)
        val optional = agreement(4, required = false, type = TermType.LOCATION)
        assign(7, required, optional)
        authenticate(7)
        val viewed = snapshot()

        val selected = """[{"termId":3,"isAgreed":true},{"termId":4,"isAgreed":true}]"""
        val deselected = """[{"termId":3,"isAgreed":true},{"termId":4,"isAgreed":false}]"""
        submit(selected, viewed).andExpect(status().isOk)
        val originallyAgreed = optional.agreedDatetime

        submit(deselected, viewed).andExpect(status().isConflict)
            .andExpect(jsonPath("$.code").value("TERM_AGREEMENT_STATE_CHANGED"))
        submit(deselected).andExpect(status().isConflict)
            .andExpect(jsonPath("$.code").value("TERM_AGREEMENT_STATE_CHANGED"))
        mvc.perform(get("/api/v1/terms"))
            .andExpect(jsonPath("$.terms[1].isAgreed").value(true))
            .andExpect(jsonPath("$.snapshot").value(viewed))
        submit(selected, viewed).andExpect(status().isOk)
        assertTrue(optional.isAgreed)
        assertEquals(originallyAgreed, optional.agreedDatetime)
    }

    @Test
    fun `existing disabled required blocker and ambiguous display fail closed for all clients`() {
        authenticate(7)
        val active = agreement(3)
        assign(7, active, agreement(4, enabled = false))
        submit("""[{"termId":3,"isAgreed":true}]""", snapshot())
            .andExpect(status().isConflict).andExpect(jsonPath("$.code").value("TERM_AGREEMENT_UNAVAILABLE"))

        val anotherVersion = agreement(4)
        assign(7, active, anotherVersion)
        val decisions = """[{"termId":3,"isAgreed":true},{"termId":4,"isAgreed":true}]"""
        submit(decisions)
            .andExpect(status().isConflict).andExpect(jsonPath("$.code").value("TERM_AGREEMENT_UNAVAILABLE"))
        submit(decisions, snapshot())
            .andExpect(status().isConflict).andExpect(jsonPath("$.code").value("TERM_AGREEMENT_UNAVAILABLE"))
        assertFalse(active.isAgreed)
        assertFalse(anotherVersion.isAgreed)
    }

    private fun authenticate(userId: Long) {
        SecurityContextHolder.getContext().authentication =
            UsernamePasswordAuthenticationToken("test-user", null).apply { details = AuthenticationVo(userId) }
    }

    private fun snapshot(): String =
        mvc.perform(get("/api/v1/terms")).andExpect(status().isOk)
            .andExpect(jsonPath("$.snapshot").isString)
            .andReturn().response.contentAsString.let { mapper.readTree(it)["snapshot"].asText() }

    private fun submit(decisions: String, snapshot: String? = null) =
        mvc.perform(patch("/api/v1/users/agreement").contentType(MediaType.APPLICATION_JSON)
            .content(if (snapshot == null) """{"requests":$decisions}""" else """{"requests":$decisions,"snapshot":"$snapshot"}"""))

    private fun assign(userId: Long, vararg agreements: UserAgreement) {
        `when`(assignments.findAssignedByUserId(userId, false)).thenReturn(agreements.toList())
        `when`(assignments.findAssignedByUserId(userId, true)).thenReturn(agreements.toList())
    }

    private fun agreement(
        id: Int,
        userId: Long = 7,
        enabled: Boolean = true,
        required: Boolean = true,
        version: String = "1",
        type: TermType = TermType.SERVICE,
    ) = UserAgreement(User(userId), Term(id, type, "https://example.test/$id", version, required, enabled), isAgreed = false)
}

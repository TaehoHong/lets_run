package com.example.running.domain.goal.controller

import com.example.running.domain.common.enums.AuthorityType
import com.example.running.domain.goal.controller.dto.WeeklyGoalResponse
import com.example.running.domain.goal.enums.WeeklyGoalType
import com.example.running.domain.goal.service.WeeklyGoalService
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
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import org.mockito.Mockito.mock
import org.mockito.Mockito.verifyNoInteractions
import org.mockito.Mockito.`when`
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.http.MediaType
import org.springframework.mock.web.MockServletContext
import org.springframework.test.context.support.TestPropertySourceUtils
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.content
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import org.springframework.test.web.servlet.setup.DefaultMockMvcBuilder
import org.springframework.test.web.servlet.setup.MockMvcBuilders
import org.springframework.web.context.support.AnnotationConfigWebApplicationContext
import org.springframework.web.servlet.config.annotation.EnableWebMvc
import java.time.LocalDate

class WeeklyGoalHttpTest {
    @Configuration
    @EnableWebMvc
    class Config {
        @Bean fun mapper(): ObjectMapper = jacksonObjectMapper()
        @Bean fun goals(): WeeklyGoalService = mock(WeeklyGoalService::class.java)
        @Bean fun tokens(): TokenService = mock(TokenService::class.java)
    }

    private lateinit var context: AnnotationConfigWebApplicationContext
    private lateinit var mvc: MockMvc
    private lateinit var goals: WeeklyGoalService

    @BeforeEach
    fun setup() {
        context = AnnotationConfigWebApplicationContext().apply {
            servletContext = MockServletContext()
            TestPropertySourceUtils.addInlinedPropertiesToEnvironment(
                this, "token.expiration.access=3600", "token.expiration.refresh=7200",
            )
            register(Config::class.java, SecurityConfig::class.java, AuthenticationFilter::class.java,
                JwtAuthenticationEntryPoint::class.java, CustomAccessDeniedHandler::class.java,
                WeeklyGoalController::class.java, ControllerAdvice::class.java)
            refresh()
        }
        goals = context.getBean(WeeklyGoalService::class.java)
        val tokens = context.getBean(TokenService::class.java)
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
    fun `goals need a login and always belong to the JWT owner`() {
        mvc.perform(get(PATH)).andExpect(status().isUnauthorized)
        val saved = WeeklyGoalResponse(WeeklyGoalType.DISTANCE, 7500, LocalDate.parse("2026-12-14"),
            LocalDate.parse("2026-12-20"), 2, 5200, 4, hasRestPass = true, restedLastWeek = false)
        `when`(goals.update(7, WeeklyGoalType.DISTANCE, 7500)).thenReturn(saved)
        mvc.perform(put(PATH).header("Authorization", "Bearer runner").contentType(MediaType.APPLICATION_JSON)
            .content("""{"goalType":"DISTANCE","goalValue":7500,"userId":99}"""))
            .andExpect(status().isOk)
            .andExpect(content().json("""
                {"goalType":"DISTANCE","goalValue":7500,"weekStart":"2026-12-14","weekEnd":"2026-12-20",
                 "runDays":2,"distance":5200,"streakWeeks":4,"hasRestPass":true,"restedLastWeek":false}
            """.trimIndent(), true))
    }

    @ParameterizedTest
    @ValueSource(strings = ["{", "{}", """{"goalType":"DAYS"}""", """{"goalValue":3}""", """{"goalType":"STEPS","goalValue":3}"""])
    fun `malformed goals are a client error`(body: String) {
        mvc.perform(put(PATH).header("Authorization", "Bearer runner").contentType(MediaType.APPLICATION_JSON)
            .content(body)).andExpect(status().isBadRequest)
        verifyNoInteractions(goals)
    }

    private companion object {
        const val PATH = "/api/v1/weekly-goal"
    }
}

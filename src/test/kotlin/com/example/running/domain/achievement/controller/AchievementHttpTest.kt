package com.example.running.domain.achievement.controller

import com.example.running.domain.common.enums.AuthorityType
import com.example.running.domain.achievement.controller.dto.AchievementCheckResponse
import com.example.running.domain.achievement.controller.dto.NewAchievementResponse
import com.example.running.domain.achievement.controller.dto.TitleResponse
import com.example.running.domain.achievement.service.AchievementService
import com.example.running.domain.achievement.service.TitleService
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
import org.mockito.Mockito.mock
import org.mockito.Mockito.verify
import org.mockito.Mockito.verifyNoInteractions
import org.mockito.Mockito.`when`
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.http.MediaType
import org.springframework.mock.web.MockServletContext
import org.springframework.test.context.support.TestPropertySourceUtils
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.content
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import org.springframework.test.web.servlet.setup.DefaultMockMvcBuilder
import org.springframework.test.web.servlet.setup.MockMvcBuilders
import org.springframework.web.context.support.AnnotationConfigWebApplicationContext
import org.springframework.web.servlet.config.annotation.EnableWebMvc

class AchievementHttpTest {
    @Configuration
    @EnableWebMvc
    class Config {
        @Bean fun mapper(): ObjectMapper = jacksonObjectMapper()
        @Bean fun achievements(): AchievementService = mock(AchievementService::class.java)
        @Bean fun titles(): TitleService = mock(TitleService::class.java)
        @Bean fun tokens(): TokenService = mock(TokenService::class.java)
    }

    private lateinit var context: AnnotationConfigWebApplicationContext
    private lateinit var mvc: MockMvc
    private lateinit var achievements: AchievementService
    private lateinit var titles: TitleService

    @BeforeEach
    fun setup() {
        context = AnnotationConfigWebApplicationContext().apply {
            servletContext = MockServletContext()
            TestPropertySourceUtils.addInlinedPropertiesToEnvironment(
                this, "token.expiration.access=3600", "token.expiration.refresh=7200",
            )
            register(Config::class.java, SecurityConfig::class.java, AuthenticationFilter::class.java,
                JwtAuthenticationEntryPoint::class.java, CustomAccessDeniedHandler::class.java,
                AchievementController::class.java, ControllerAdvice::class.java)
            refresh()
        }
        achievements = context.getBean(AchievementService::class.java)
        titles = context.getBean(TitleService::class.java)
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
    fun `every path needs a login`() {
        listOf(get("$API/achievements/me"), post("$API/achievements/check"), get("$API/titles/me"),
            put("$API/titles/main").contentType(MediaType.APPLICATION_JSON).content("{}"))
            .forEach { mvc.perform(it).andExpect(status().isUnauthorized) }
        verifyNoInteractions(achievements, titles)
    }

    @Test
    fun `checks and titles always belong to the JWT owner`() {
        `when`(achievements.check(7)).thenReturn(AchievementCheckResponse(
            listOf(NewAchievementResponse("RUNNING_COUNT", 1, 1)), listOf("새싹 러너"), 100, 150))
        mvc.perform(post("$API/achievements/check").param("userId", "99").header("Authorization", "Bearer runner"))
            .andExpect(status().isOk).andExpect(content().json("""
                {"achievements":[{"code":"RUNNING_COUNT","stage":1,"goal":1}],"titles":["새싹 러너"],
                 "rewardPoint":100,"totalPoint":150}""", true))

        `when`(titles.setMain(7, 3)).thenReturn(listOf(TitleResponse(3, "한강 단골", "누적 100km", true, true)))
        mvc.perform(put("$API/titles/main").header("Authorization", "Bearer runner")
            .contentType(MediaType.APPLICATION_JSON).content("""{"titleId":3,"userId":99}"""))
            .andExpect(status().isOk).andExpect(content().json("""
                [{"id":3,"name":"한강 단골","description":"누적 100km","isAcquired":true,"isMain":true}]""", true))
        mvc.perform(put("$API/titles/main").header("Authorization", "Bearer runner")
            .contentType(MediaType.APPLICATION_JSON).content("""{"titleId":null}""")).andExpect(status().isOk)
        verify(titles).setMain(7, null)
        mvc.perform(put("$API/titles/main").header("Authorization", "Bearer runner")
            .contentType(MediaType.APPLICATION_JSON).content("{")).andExpect(status().isBadRequest)
    }

    private companion object {
        const val API = "/api/v1"
    }
}

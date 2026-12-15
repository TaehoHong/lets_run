package com.example.running.domain.activitylog.controller

import com.example.running.common.filter.RequestResponseWrapperFilter
import com.example.running.domain.activitylog.controller.dto.ActivityLogBatchRequest
import com.example.running.domain.activitylog.controller.dto.ActivityLogRequest
import com.example.running.domain.activitylog.model.ActivityLogEvent
import com.example.running.domain.activitylog.model.ActivityLogType
import com.example.running.domain.activitylog.service.ActivityLogService
import com.example.running.domain.common.enums.AuthorityType
import com.example.running.exception.ControllerAdvice
import com.example.running.security.SecurityConfig
import com.example.running.security.filter.AuthenticationFilter
import com.example.running.security.service.CustomAccessDeniedHandler
import com.example.running.security.service.JwtAuthenticationEntryPoint
import com.example.running.security.service.TokenService
import com.fasterxml.jackson.module.kotlin.jacksonObjectMapper
import jakarta.servlet.Filter
import org.junit.jupiter.api.Test
import org.mockito.ArgumentMatchers.any
import org.mockito.ArgumentMatchers.anyList
import org.mockito.ArgumentMatchers.anyLong
import org.mockito.Mockito.doThrow
import org.mockito.Mockito.mock
import org.mockito.Mockito.mockingDetails
import org.mockito.Mockito.verifyNoInteractions
import org.mockito.Mockito.`when`
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.dao.DataAccessResourceFailureException
import org.springframework.http.MediaType
import org.springframework.mock.web.MockServletContext
import org.springframework.test.context.support.TestPropertySourceUtils
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import org.springframework.test.web.servlet.setup.DefaultMockMvcBuilder
import org.springframework.test.web.servlet.setup.MockMvcBuilders
import org.springframework.web.context.support.AnnotationConfigWebApplicationContext
import org.springframework.web.servlet.config.annotation.EnableWebMvc
import java.time.LocalDateTime
import java.util.UUID
import kotlin.test.assertEquals

class ActivityLogHttpTest {
    @Configuration
    @EnableWebMvc
    class Config {
        @Bean fun mapper() = jacksonObjectMapper()
        @Bean fun writer() = mock(ActivityLogService::class.java)
        @Bean fun tokens() = mock(TokenService::class.java).apply {
            `when`(verify("Bearer fixture")).thenReturn(true)
            `when`(getId("fixture")).thenReturn("17")
            `when`(getEmail("fixture")).thenReturn("fixture")
            `when`(getAuthorityType("fixture")).thenReturn(AuthorityType.USER)
        }
    }

    @Test
    fun `authenticated submission persists a batch with the token member without aspect configuration`() = withServer { mvc, store ->
        val batch = ActivityLogBatchRequest(listOf(
            ActivityLogRequest(ActivityLogType.RUN_SHARE, UUID.randomUUID()),
            ActivityLogRequest(ActivityLogType.LOGOUT, UUID.randomUUID()),
        ))
        val body = jacksonObjectMapper().writeValueAsString(batch)
        mvc.perform(post("/api/v1/user-activity").contentType(MediaType.APPLICATION_JSON).content(body))
            .andExpect(status().isUnauthorized)
        verifyNoInteractions(store)
        mvc.perform(post("/api/v1/user-activity").header("Authorization", "Bearer fixture")
            .contentType(MediaType.APPLICATION_JSON).content(body))
            .andExpect(status().isNoContent)
        val write = mockingDetails(store).invocations.single()
        assertEquals(17L, write.getArgument<Long>(0))
        assertEquals(batch.events.map { ActivityLogEvent(it.event, it.eventId) }, write.getArgument<List<ActivityLogEvent>>(1))
    }

    @Test
    fun `batch length malformed JSON and body size are validated before storage`() = withServer { mvc, store ->
        val invalid = ActivityLogBatchRequest(List(201) { ActivityLogRequest(ActivityLogType.RUN_PAUSE, UUID.randomUUID()) })
        val request = post("/api/v1/user-activity").header("Authorization", "Bearer fixture").contentType(MediaType.APPLICATION_JSON)
        mvc.perform(request.content(jacksonObjectMapper().writeValueAsString(invalid))).andExpect(status().isBadRequest)
        mvc.perform(request.content("""{"events":[{"event":"RUN_PAUSE","eventId":"unreadable"}]}"""))
            .andExpect(status().isBadRequest)
        mvc.perform(request.content(" ".repeat(32 * 1024 + 1))).andExpect(status().isPayloadTooLarge)
        verifyNoInteractions(store)
    }

    @Test
    fun `an app batch containing a server activity is rejected before storage`() = withServer { mvc, store ->
        val batch = ActivityLogBatchRequest(listOf(
            ActivityLogRequest(ActivityLogType.RUN_SHARE, UUID.randomUUID()),
            ActivityLogRequest(ActivityLogType.ITEM_PURCHASE, UUID.randomUUID()),
        ))
        mvc.perform(post("/api/v1/user-activity").header("Authorization", "Bearer fixture")
            .contentType(MediaType.APPLICATION_JSON).content(jacksonObjectMapper().writeValueAsString(batch)))
            .andExpect(status().isBadRequest)
        verifyNoInteractions(store)
    }

    @Test
    fun `storage failure returns a retryable response`() = withServer { mvc, store ->
        doThrow(DataAccessResourceFailureException("fixture failure"))
            .`when`(store).saveAll(anyLong(), anyList(), any(LocalDateTime::class.java) ?: LocalDateTime.MIN)
        val batch = ActivityLogBatchRequest(listOf(ActivityLogRequest(ActivityLogType.RUN_SHARE, UUID.randomUUID())))
        mvc.perform(post("/api/v1/user-activity").header("Authorization", "Bearer fixture")
            .contentType(MediaType.APPLICATION_JSON).content(jacksonObjectMapper().writeValueAsString(batch)))
            .andExpect(status().isServiceUnavailable)
    }

    private fun withServer(test: (MockMvc, ActivityLogService) -> Unit) {
        AnnotationConfigWebApplicationContext().use { context ->
            context.servletContext = MockServletContext()
            TestPropertySourceUtils.addInlinedPropertiesToEnvironment(context,
                "token.expiration.access=3600", "token.expiration.refresh=7200")
            context.register(Config::class.java, SecurityConfig::class.java, AuthenticationFilter::class.java,
                JwtAuthenticationEntryPoint::class.java, CustomAccessDeniedHandler::class.java, ActivityLogController::class.java,
                ControllerAdvice::class.java)
            context.refresh()
            val mvc = MockMvcBuilders.webAppContextSetup(context).addFilters<DefaultMockMvcBuilder>(
                RequestResponseWrapperFilter(),
                context.getBean("springSecurityFilterChain", Filter::class.java),
            ).build()
            test(mvc, context.getBean(ActivityLogService::class.java))
        }
    }
}

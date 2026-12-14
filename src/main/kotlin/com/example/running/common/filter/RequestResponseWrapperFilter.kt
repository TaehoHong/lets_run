package com.example.running.common.filter

import com.example.running.common.MultipleReadableRequestWrapper
import com.example.running.common.RequestBodyTooLargeException
import com.example.running.mcp.config.McpEndpoints
import jakarta.servlet.FilterChain
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.springframework.stereotype.Component
import org.springframework.web.filter.OncePerRequestFilter
import org.springframework.web.util.ContentCachingResponseWrapper
import java.time.Instant

@Component
class RequestResponseWrapperFilter(
    private val completedRecordMaxBytes: Int = 32 * 1024 * 1024,
): OncePerRequestFilter() {

    override fun shouldNotFilter(request: HttpServletRequest): Boolean =
        McpEndpoints.matches(request) || McpEndpoints.matchesOAuth(request) ||
            McpEndpoints.path(request) == McpEndpoints.APP_PREVIEW_CODE

    override fun doFilterInternal(request: HttpServletRequest, response: HttpServletResponse, filterChain: FilterChain) {

        if (request.requestURI == "/api/v1/running" || request.requestURI.startsWith("/api/v1/running/")) {
            request.setAttribute("running.receivedAt", Instant.now())
        }

        val completedRecord = request.method == "POST" && request.requestURI == "/api/v1/running/completed-records"
        val activityBatch = request.method == "POST" && request.requestURI == "/api/v1/user-activity"
        val maxBytes = when {
            completedRecord -> completedRecordMaxBytes
            activityBatch -> 32 * 1024
            else -> null
        }
        val sizeError = if (activityBatch) "Activity batch exceeds request size limit" else "Completed running record exceeds request size limit"
        if (maxBytes != null && request.contentLengthLong > maxBytes) {
            rejectOversized(response, sizeError)
            return
        }
        val wrappedRequest = try {
            if (maxBytes != null) MultipleReadableRequestWrapper(request, maxBytes)
            else if (request.method == "POST" && request.requestURI == "/api/v1/garmin/webhook") request
            else MultipleReadableRequestWrapper(request)
        } catch (_: RequestBodyTooLargeException) {
            rejectOversized(response, sizeError)
            return
        }
        val wrappedResponse = ContentCachingResponseWrapper(response)
        filterChain.doFilter(wrappedRequest, wrappedResponse)

        wrappedResponse.copyBodyToResponse()
    }

    private fun rejectOversized(response: HttpServletResponse, message: String) {
        response.status = HttpServletResponse.SC_REQUEST_ENTITY_TOO_LARGE
        response.contentType = "application/json"
        response.writer.write("{\"message\":\"$message\"}")
    }
}

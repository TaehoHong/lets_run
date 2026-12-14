package com.example.running.mcp.security

import com.example.running.domain.running.enums.RunningRecordSource
import io.modelcontextprotocol.common.McpTransportContext
import jakarta.servlet.http.HttpServletRequest

class McpAccess(val memberId: Long, allowedSources: Set<RunningRecordSource>) {
    val allowedSources: Set<RunningRecordSource> = java.util.Set.copyOf(allowedSources)

    init {
        require(memberId > 0)
    }

    companion object {
        internal const val KEY = "com.example.running.mcp.access"

        fun require(context: McpTransportContext): McpAccess =
            checkNotNull(context.get(KEY) as? McpAccess) { "MCP authorization is required" }

        internal fun extract(request: HttpServletRequest): McpTransportContext =
            McpTransportContext.create(mapOf(KEY to checkNotNull(request.getAttribute(KEY) as? McpAccess)))
    }
}

/** Always verify the token and the current connection, consent, and member status. */
fun interface McpTokenVerifier {
    fun verify(token: String): McpAuthorization
}

sealed interface McpAuthorization {
    data class Granted(val access: McpAccess) : McpAuthorization
    data object InvalidToken : McpAuthorization
    data object InsufficientScope : McpAuthorization
}

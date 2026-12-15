package com.example.running.domain.league.repository

import com.example.running.domain.league.enums.BotType
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Repository

data class LeagueRankEntry(
    val participantId: Long, val userId: Long?, val distance: Long, val isBot: Boolean, val botType: BotType? = null
)

@Repository
class LeagueRankRepository(private val jdbc: JdbcTemplate) {
    fun lockActiveSession(sessionId: Long): Int? = jdbc.query("""
        SELECT tier_id FROM league_session WHERE id = ? AND state = 'ACTIVE'
            AND start_datetime <= UTC_TIMESTAMP() AND end_datetime > UTC_TIMESTAMP()
        FOR UPDATE
    """.trimIndent(), { row, _ -> row.getInt("tier_id") }, sessionId).firstOrNull()

    // Rank-changing transactions use READ COMMITTED and hold the session lock across both reads.
    fun currentRanks(sessionId: Long): List<LeagueRankEntry> = jdbc.query("""
        SELECT id, user_id, total_distance, is_bot, bot_type
        FROM league_participant WHERE session_id = ?
        ORDER BY total_distance DESC, distance_achieved_at ASC, id ASC
    """.trimIndent(), { row, _ ->
        LeagueRankEntry(row.getLong("id"), row.getObject("user_id", java.lang.Long::class.java)?.toLong(),
            row.getLong("total_distance"), row.getBoolean("is_bot"), row.getString("bot_type")?.let(BotType::valueOf))
    }, sessionId)
}

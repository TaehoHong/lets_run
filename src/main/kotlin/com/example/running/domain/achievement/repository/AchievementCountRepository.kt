package com.example.running.domain.achievement.repository

import com.example.running.domain.point.enums.PointTypeName
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate
import org.springframework.stereotype.Repository

data class LeagueCounts(val promotions: Int, val rebirths: Int, val podiums: Int, val wins: Int)

/** Counts taken from histories owned by other domains. */
@Repository
class AchievementCountRepository(private val jdbc: NamedParameterJdbcTemplate) {

    fun league(userId: Long): LeagueCounts = jdbc.query(
        """
        SELECT COUNT(CASE WHEN promotion_status = 'PROMOTED' THEN 1 END),
            COUNT(CASE WHEN promotion_status = 'REBIRTH' THEN 1 END),
            COUNT(CASE WHEN final_rank <= 3 THEN 1 END),
            COUNT(CASE WHEN final_rank = 1 THEN 1 END)
        FROM league_participant
        WHERE user_id = :userId AND is_bot = 0 AND total_distance > 0
        """.trimIndent(), mapOf("userId" to userId)
    ) { rs, _ -> LeagueCounts(rs.getInt(1), rs.getInt(2), rs.getInt(3), rs.getInt(4)) }.single()

    /** Free items pass through the same purchase flow with a price of 0. */
    fun paidItems(userId: Long): Int = checkNotNull(jdbc.queryForObject(
        """
        SELECT COUNT(*) FROM user_point_history
        WHERE user_id = :userId AND point_type_id = :type AND point < 0 AND is_deleted = 0
        """.trimIndent(), mapOf("userId" to userId, "type" to PointTypeName.PURCHASE_ITEM.id), Int::class.java
    ))
}

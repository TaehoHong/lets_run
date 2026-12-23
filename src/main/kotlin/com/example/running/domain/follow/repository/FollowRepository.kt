package com.example.running.domain.follow.repository

import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate
import org.springframework.stereotype.Repository

data class FriendProfile(val code: String, val sharing: Boolean)
data class FriendMember(val id: Long, val nickname: String)
data class FriendLookup(val member: FriendMember, val following: Boolean)
data class FollowCounts(val following: Int, val followers: Int)

@Repository
class FollowRepository(private val jdbc: NamedParameterJdbcTemplate) {

    fun profile(userId: Long): FriendProfile? = jdbc.query(
        """
        SELECT u.friend_code, COALESCE(c.share_distance, FALSE)
        FROM user u LEFT JOIN user_configuration c ON c.user_id = u.id
        WHERE u.id = :userId AND u.friend_code IS NOT NULL
        """.trimIndent(), mapOf("userId" to userId)
    ) { rs, _ -> FriendProfile(rs.getString(1), rs.getBoolean(2)) }.singleOrNull()

    fun assignCode(userId: Long, code: String) {
        jdbc.update(
            "UPDATE user SET friend_code = :code WHERE id = :userId",
            mapOf("userId" to userId, "code" to code)
        )
    }

    fun lookup(userId: Long, code: String): FriendLookup? = jdbc.query(
        """
        SELECT u.id, u.nickname, EXISTS (
            SELECT 1 FROM user_follow f WHERE f.follower_id = :userId AND f.following_id = u.id
        ) AS following
        FROM user u
        WHERE u.friend_code = :code AND $ACTIVE_USER
        """.trimIndent(), mapOf("userId" to userId, "code" to code)
    ) { rs, _ -> FriendLookup(FriendMember(rs.getLong("id"), rs.getString("nickname")), rs.getBoolean("following")) }
        .singleOrNull()

    fun nickname(code: String): String? = jdbc.queryForList(
        "SELECT u.nickname FROM user u WHERE u.friend_code = :code AND $ACTIVE_USER",
        mapOf("code" to code), String::class.java
    ).singleOrNull()

    fun counts(userId: Long): FollowCounts = jdbc.query(
        """
        SELECT (
            SELECT COUNT(*) FROM user_follow f JOIN user u ON u.id = f.following_id
            WHERE f.follower_id = :userId AND $ACTIVE_USER
        ) AS following_count, (
            SELECT COUNT(*) FROM user_follow f JOIN user u ON u.id = f.follower_id
            WHERE f.following_id = :userId AND $ACTIVE_USER
        ) AS follower_count
        """.trimIndent(), mapOf("userId" to userId)
    ) { rs, _ -> FollowCounts(rs.getInt("following_count"), rs.getInt("follower_count")) }.single()

    fun following(userId: Long): List<FriendMember> = jdbc.query(
        """
        SELECT u.id, u.nickname FROM user_follow f JOIN user u ON u.id = f.following_id
        WHERE f.follower_id = :userId AND $ACTIVE_USER
        ORDER BY f.created_datetime DESC, u.id
        """.trimIndent(), mapOf("userId" to userId)
    ) { rs, _ -> FriendMember(rs.getLong("id"), rs.getString("nickname")) }

    fun followers(userId: Long): List<FriendMember> = jdbc.query(
        """
        SELECT u.id, u.nickname FROM user_follow f JOIN user u ON u.id = f.follower_id
        WHERE f.following_id = :userId AND $ACTIVE_USER
        ORDER BY f.created_datetime DESC, u.id
        """.trimIndent(), mapOf("userId" to userId)
    ) { rs, _ -> FriendMember(rs.getLong("id"), rs.getString("nickname")) }

    fun sharingFollowing(userId: Long): List<FriendMember> = jdbc.query(
        """
        SELECT u.id, u.nickname
        FROM user_follow f
        JOIN user u ON u.id = f.following_id
        JOIN user_configuration c ON c.user_id = u.id
        WHERE f.follower_id = :userId AND $ACTIVE_USER AND c.share_distance = TRUE
        """.trimIndent(), mapOf("userId" to userId)
    ) { rs, _ -> FriendMember(rs.getLong("id"), rs.getString("nickname")) }

    fun follow(userId: Long, targetId: Long) {
        jdbc.update(
            """
            INSERT INTO user_follow (follower_id, following_id) VALUES (:userId, :targetId)
            ON DUPLICATE KEY UPDATE following_id = following_id
            """.trimIndent(), mapOf("userId" to userId, "targetId" to targetId)
        )
    }

    fun unfollow(userId: Long, targetId: Long) {
        jdbc.update(
            "DELETE FROM user_follow WHERE follower_id = :userId AND following_id = :targetId",
            mapOf("userId" to userId, "targetId" to targetId)
        )
    }

    fun updateSharing(userId: Long, sharing: Boolean) {
        if (!sharing) {
            jdbc.update("UPDATE user_configuration SET share_distance = FALSE WHERE user_id = :userId",
                mapOf("userId" to userId))
            return
        }
        jdbc.update(
            """
            INSERT INTO user_configuration (user_id, share_distance) VALUES (:userId, TRUE)
            ON DUPLICATE KEY UPDATE share_distance = TRUE
            """.trimIndent(), mapOf("userId" to userId)
        )
    }

    /** The caller holds the active user row lock in the withdrawal transaction. */
    fun deleteMember(userId: Long) {
        val params = mapOf("userId" to userId)
        jdbc.update(
            """
            DELETE FROM user_follow WHERE follower_id = :userId OR following_id = :userId
            ORDER BY follower_id, following_id
            """.trimIndent(), params
        )
        jdbc.update("UPDATE user SET friend_code = NULL WHERE id = :userId", params)
        updateSharing(userId, false)
    }

    private companion object {
        const val ACTIVE_USER = "u.is_enabled = TRUE AND u.is_deleted = FALSE"
    }
}

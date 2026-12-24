package com.example.running.domain.follow.repository

import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate
import org.springframework.stereotype.Repository

data class FriendProfile(val code: String, val sharing: Boolean)
data class FriendMember(val id: Long, val nickname: String)
data class FriendLookup(val member: FriendMember, val following: Boolean)
data class InvitationLink(val id: Long, val inviter: FriendMember)
data class ReceivedInvitation(val id: Long, val inviter: FriendMember, val status: String)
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

    fun issueLink(userId: Long, hash: String) {
        jdbc.update(
            "INSERT INTO user_invitation (inviter_id, token_hash, status) VALUES (:userId, :hash, 'ACTIVE')",
            mapOf("userId" to userId, "hash" to hash)
        )
    }

    fun activeLink(hash: String, lock: Boolean = false): InvitationLink? = jdbc.query(
        """
        SELECT l.id, u.id, u.nickname FROM user_invitation l JOIN user u ON u.id = l.inviter_id
        WHERE l.token_hash = :hash AND $ACTIVE_LINK AND $ACTIVE_USER
        ${if (lock) "FOR UPDATE" else ""}
        """.trimIndent(), mapOf("hash" to hash)
    ) { rs, _ -> InvitationLink(rs.getLong(1), FriendMember(rs.getLong(2), rs.getString(3))) }.singleOrNull()

    /** An explicit reopen may resume a dismissed invitation, never a completed one. */
    fun openInvitation(userId: Long, linkId: Long): Long? {
        val params = mapOf("userId" to userId, "linkId" to linkId)
        jdbc.update(
            """
            INSERT INTO user_invitation (link_id, invitee_id, status) VALUES (:linkId, :userId, 'PENDING')
            ON DUPLICATE KEY UPDATE status = IF(status = 'DISMISSED', 'PENDING', status)
            """.trimIndent(), params
        )
        return jdbc.queryForList(
            "SELECT id FROM user_invitation WHERE link_id = :linkId AND invitee_id = :userId AND status = 'PENDING'",
            params, Long::class.java
        ).singleOrNull()
    }

    fun pendingInvitations(userId: Long): List<ReceivedInvitation> =
        invitations(userId, null, false)

    fun invitation(userId: Long, id: Long, lock: Boolean = false): ReceivedInvitation? =
        invitations(userId, id, lock).singleOrNull()

    private fun invitations(userId: Long, id: Long?, lock: Boolean): List<ReceivedInvitation> = jdbc.query(
        """
        SELECT r.id, u.id, u.nickname, r.status
        FROM user_invitation r JOIN user_invitation l ON l.id = r.link_id
        JOIN user u ON u.id = l.inviter_id
        WHERE r.invitee_id = :userId AND $ACTIVE_LINK AND $ACTIVE_USER
          AND ${if (id == null) "r.status = 'PENDING'" else "r.id = :id"}
        ORDER BY r.created_datetime, r.id
        ${if (lock) "FOR UPDATE" else ""}
        """.trimIndent(), mapOf("userId" to userId, "id" to id)
    ) { rs, _ -> ReceivedInvitation(rs.getLong(1), FriendMember(rs.getLong(2), rs.getString(3)), rs.getString(4)) }

    fun finishInvitation(userId: Long, id: Long, status: String) {
        jdbc.update(
            """
            UPDATE user_invitation SET status = :status
            WHERE id = :id AND invitee_id = :userId AND status = 'PENDING'
            """.trimIndent(), mapOf("userId" to userId, "id" to id, "status" to status)
        )
    }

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
        // Delete incoming and outgoing receipts before their parent links (self-referencing FK).
        jdbc.update(
            """
            DELETE r FROM user_invitation r JOIN user_invitation l ON l.id = r.link_id
            WHERE r.invitee_id = :userId OR l.inviter_id = :userId
            """.trimIndent(), params
        )
        jdbc.update("DELETE FROM user_invitation WHERE inviter_id = :userId", params)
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
        const val ACTIVE_LINK = "l.status = 'ACTIVE' AND (l.expired_datetime IS NULL OR l.expired_datetime > CURRENT_TIMESTAMP)"
        const val ACTIVE_USER = "u.is_enabled = TRUE AND u.is_deleted = FALSE"
    }
}

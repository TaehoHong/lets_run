package com.example.running.domain.follow.service

import com.example.running.domain.follow.controller.dto.FriendLookupResponse
import com.example.running.domain.follow.controller.dto.FriendProfileResponse
import com.example.running.domain.follow.controller.dto.FriendRankingEntry
import com.example.running.domain.follow.controller.dto.FriendRankingResponse
import com.example.running.domain.follow.controller.dto.FriendResponse
import com.example.running.domain.follow.repository.FollowRepository
import com.example.running.domain.follow.repository.FriendLookup
import com.example.running.domain.follow.repository.FriendMember
import com.example.running.domain.league.service.LeagueParticipantService
import com.example.running.domain.league.service.LeagueSessionService
import com.example.running.domain.running.repository.RunningRecordRepository
import com.example.running.domain.user.repository.UserRepository
import com.example.running.domain.user.service.dto.UserDto
import com.example.running.exception.ApiError
import com.example.running.exception.ApiException
import org.springframework.dao.DuplicateKeyException
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional
import java.security.SecureRandom
import java.util.Locale

@Service
class FollowService(
    private val follow: FollowRepository,
    private val users: UserRepository,
    private val records: RunningRecordRepository,
    private val sessions: LeagueSessionService,
    private val participants: LeagueParticipantService
) {

    @Transactional(isolation = Isolation.READ_COMMITTED)
    fun getMe(userId: Long): FriendProfileResponse {
        requireActiveForUpdate(userId, ApiError.NOT_FOUND_USER)
        val profile = follow.profile(userId) ?: run {
            initializeCode(userId)
            checkNotNull(follow.profile(userId))
        }
        val counts = follow.counts(userId)
        return FriendProfileResponse(profile.code, profile.sharing, counts.following, counts.followers)
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun lookup(userId: Long, code: String): FriendLookupResponse {
        requireActive(userId)
        val (member, following) = lookupOther(userId, code)
        val avatar = participants.currentAvatars(listOf(member.id))[member.id]
        return FriendLookupResponse(member.id, member.nickname, avatar, following)
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun following(userId: Long): List<FriendResponse> {
        requireActive(userId)
        return withAvatars(follow.following(userId))
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun followers(userId: Long): List<FriendResponse> {
        requireActive(userId)
        return withAvatars(follow.followers(userId))
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    fun follow(userId: Long, code: String) {
        follow.follow(userId, lockWithOther(userId, code))
    }

    /** 초대한 사람은 링크를 보내면서 동의했으므로 양쪽을 함께 등록한다. */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    fun acceptInvitation(userId: Long, code: String) {
        val inviterId = lockWithOther(userId, code)
        follow.follow(userId, inviterId)
        follow.follow(inviterId, userId)
    }

    /** 링크를 받은 사람은 로그인 전에도 초대한 사람의 닉네임을 볼 수 있다. */
    fun inviter(code: String): String? =
        code.takeIf(CODE_FORMAT::matches)?.let { follow.nickname(it.lowercase(Locale.ROOT)) }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    fun unfollow(userId: Long, targetId: Long) {
        requireActiveForUpdate(userId, ApiError.NOT_FOUND_USER)
        follow.unfollow(userId, targetId)
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    fun setSharing(userId: Long, sharing: Boolean) {
        requireActive(userId)
        follow.updateSharing(userId, sharing)
        // If withdrawal committed while the configuration row was locked, roll this write back.
        requireActive(userId)
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun ranking(userId: Long): FriendRankingResponse {
        val me = requireActive(userId)
        val (start, end) = sessions.calculateSeasonPeriod()
        val members = follow.sharingFollowing(userId) + FriendMember(userId, me.nickname)
        val distances = records.sumIncludedDistanceByUserIdsAndEndDatetimeBetween(
            members.map { it.id }, start, end
        )
        val ranked = members.mapNotNull { member ->
            distances[member.id]?.takeIf { it > 0 }?.let { member to it }
        }.sortedWith(compareByDescending<Pair<FriendMember, Long>> { it.second }.thenBy { it.first.id })
        val avatars = participants.currentAvatars(ranked.map { it.first.id })
        var previousDistance: Long? = null
        var rank = 0
        val entries = ranked.mapIndexed { index, (member, distance) ->
            if (distance != previousDistance) rank = index + 1
            previousDistance = distance
            FriendRankingEntry(member.id, member.nickname, avatars[member.id], distance, rank, member.id == userId)
        }
        return FriendRankingResponse(
            start.atZoneSameInstant(LeagueSessionService.SEOUL_ZONE).toLocalDate(),
            end.atZoneSameInstant(LeagueSessionService.SEOUL_ZONE).toLocalDate(),
            follow.counts(userId).following,
            entries
        )
    }

    private fun lockWithOther(userId: Long, code: String): Long {
        requireActive(userId)
        val targetId = lookupOther(userId, code).member.id
        listOf(userId, targetId).sorted().forEach { id ->
            requireActiveForUpdate(id, if (id == userId) ApiError.NOT_FOUND_USER else ApiError.FRIEND_CODE_NOT_FOUND)
        }
        return targetId
    }

    private fun lookupOther(userId: Long, code: String): FriendLookup {
        val compact = code.filterNot(Char::isWhitespace)
        if (!CODE_FORMAT.matches(compact)) throw ApiException(ApiError.INVALID_FRIEND_CODE)
        val match = follow.lookup(userId, compact.lowercase(Locale.ROOT))
            ?: throw ApiException(ApiError.FRIEND_CODE_NOT_FOUND)
        if (match.member.id == userId) throw ApiException(ApiError.CANNOT_FOLLOW_SELF)
        return match
    }

    private fun initializeCode(userId: Long) {
        repeat(5) {
            val code = buildString(CODE_LENGTH) {
                repeat(CODE_LENGTH) { append(ALPHABET[random.nextInt(ALPHABET.length)]) }
            }
            try {
                follow.assignCode(userId, code)
                return
            } catch (_: DuplicateKeyException) {
                // Another user owns the generated code, so try a new one.
            }
        }
        throw IllegalStateException("Could not allocate a friend code")
    }

    private fun withAvatars(members: List<FriendMember>): List<FriendResponse> {
        val avatars = participants.currentAvatars(members.map { it.id })
        return members.map { FriendResponse(it.id, it.nickname, avatars[it.id]) }
    }

    private fun requireActive(userId: Long): UserDto =
        users.findUserDto(userId) ?: throw ApiException(ApiError.NOT_FOUND_USER)

    private fun requireActiveForUpdate(userId: Long, error: ApiError) {
        val user = users.findByIdForUpdate(userId)
        if (user == null || !user.isEnabled || user.isDeleted) throw ApiException(error)
    }

    private companion object {
        const val CODE_LENGTH = 10
        const val ALPHABET = "0123456789abcdefghijklmnopqrstuvwxyz"
        val CODE_FORMAT = Regex("[A-Za-z0-9]{$CODE_LENGTH}")
        val random = SecureRandom()
    }
}

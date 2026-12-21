package com.example.running.domain.league.repository

import com.example.running.domain.league.entity.BotAvatar
import com.example.running.domain.league.entity.LeagueParticipant
import com.example.running.domain.league.entity.QLeagueParticipant
import com.example.running.domain.league.entity.QLeagueParticipant.Companion.leagueParticipant
import com.example.running.domain.league.entity.QLeagueSession.Companion.leagueSession
import com.example.running.domain.league.enums.LeagueSessionState
import com.example.running.domain.user.entity.QUser.Companion.user
import com.querydsl.jpa.JPAExpressions
import com.querydsl.jpa.impl.JPAQueryFactory
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param
import org.springframework.stereotype.Repository
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneOffset

interface LeagueAvatarRow {
    val avatarId: Long?
    val hairColor: String?
    val itemId: Long?
    val itemName: String?
    val itemTypeId: Short?
    val unityFilePath: String?
}

data class LeagueRankingRow(
    val id: Long,
    val userId: Long?,
    val nickname: String?,
    val profileImageUrl: String?,
    val totalDistance: Long,
    val isBot: Boolean,
    override val avatarId: Long?,
    override val hairColor: String?,
    override val itemId: Long?,
    override val itemName: String?,
    override val itemTypeId: Short?,
    override val unityFilePath: String?,
    val botAvatar: BotAvatar? = null,
) : LeagueAvatarRow

data class LeagueCurrentAvatarRow(
    val userId: Long,
    override val avatarId: Long?,
    override val hairColor: String?,
    override val itemId: Long?,
    override val itemName: String?,
    override val itemTypeId: Short?,
    override val unityFilePath: String?
) : LeagueAvatarRow

@Repository
interface LeagueParticipantRepository : JpaRepository<LeagueParticipant, Long>, QLeagueParticipantRepository {

    @Query("""
        select new com.example.running.domain.league.repository.LeagueRankingRow(
            p.id, u.id, case when p.isBot = true then p.botName else u.nickname end,
            u.profileImageUrl, p.totalDistance, p.isBot, a.id, a.hairColor,
            i.id, i.name, i.itemType.id, i.unityFilePath, p.botAvatar
        )
        from LeagueParticipant p
        left join p.user u
        left join Avatar a on a.user = u and a.isMain = true
            and p.isBot = false and u.isEnabled = true and u.isDeleted = false
        left join AvatarUserItem equipped on equipped.avatar = a
        left join equipped.userItem owned on owned.user = u
            and owned.isEnabled = true and owned.isExpired = false
            and (owned.expireDateTime is null or owned.expireDateTime > CURRENT_TIMESTAMP)
        left join owned.item i
        where p.leagueSession.id = :sessionId
        order by p.totalDistance desc, p.distanceAchievedAt asc, p.id asc, a.id asc, i.itemType.id asc, i.id asc
    """)
    fun findRankingRows(@Param("sessionId") sessionId: Long): List<LeagueRankingRow>

    @Query("""
        select new com.example.running.domain.league.repository.LeagueCurrentAvatarRow(
            u.id, a.id, a.hairColor, i.id, i.name, i.itemType.id, i.unityFilePath
        )
        from Avatar a
        join a.user u
        left join AvatarUserItem equipped on equipped.avatar = a
        left join equipped.userItem owned on owned.user = u
            and owned.isEnabled = true and owned.isExpired = false
            and (owned.expireDateTime is null or owned.expireDateTime > CURRENT_TIMESTAMP)
        left join owned.item i
        where u.id in :userIds and u.isEnabled = true and u.isDeleted = false and a.isMain = true
        order by u.id, a.id, i.itemType.id, i.id
    """)
    fun findCurrentAvatarRows(@Param("userIds") userIds: Collection<Long>): List<LeagueCurrentAvatarRow>

    @Query("SELECT COUNT(p) FROM LeagueParticipant p WHERE p.leagueSession.id = :sessionId")
    fun countBySessionId(@Param("sessionId") sessionId: Long): Int
}

interface QLeagueParticipantRepository {
    fun findCurrentParticipantByUserId(userId: Long): LeagueParticipant?
    fun findUncheckedResultByUserId(userId: Long): LeagueParticipant?
    fun findHistoryByUserId(userId: Long, cursor: Long?, size: Int): List<LeagueParticipant>
    fun countBySessionIds(sessionIds: Collection<Long>): Map<Long, Int>
    fun findBotsToUpdateBySlot(seasonId: Long, slot: Int, today: LocalDate): List<LeagueParticipant>
    fun findAllBySessionIdWithUser(sessionId: Long): List<LeagueParticipant>
}

class QLeagueParticipantRepositoryImpl(
    private val queryFactory: JPAQueryFactory
) : QLeagueParticipantRepository {

    override fun findCurrentParticipantByUserId(userId: Long): LeagueParticipant? {
        val now = OffsetDateTime.now(ZoneOffset.UTC)

        return queryFactory
            .selectFrom(leagueParticipant)
            .join(leagueParticipant.leagueSession, leagueSession).fetchJoin()
            .where(
                leagueParticipant.user.id.eq(userId),
                leagueSession.state.eq(LeagueSessionState.ACTIVE),
                leagueSession.startDatetime.loe(now),
                leagueSession.endDatetime.goe(now)
            )
            .orderBy(
                leagueSession.startDatetime.desc(),
                leagueSession.id.desc(),
                leagueParticipant.id.desc()
            )
            .fetchFirst()
    }

    /**
     * 미확인 결과가 있는 참가자 조회
     * - 시즌이 종료됨 (isActive = false)
     * - 결과가 설정됨 (promotionStatus != null)
     * - 아직 확인하지 않음 (isResultChecked = false)
     */
    override fun findUncheckedResultByUserId(userId: Long): LeagueParticipant? {
        return queryFactory
            .selectFrom(leagueParticipant)
            .join(leagueParticipant.leagueSession, leagueSession).fetchJoin()
            .join(leagueSession.tier).fetchJoin()
            .where(
                leagueParticipant.user.id.eq(userId),
                leagueParticipant.isBot.isFalse,
                leagueParticipant.promotionStatus.isNotNull,
                leagueParticipant.isResultChecked.isFalse,
                leagueSession.isActive.isFalse
            )
            .orderBy(leagueSession.id.desc())
            .fetchFirst()
    }

    /**
     * 유저의 리그 히스토리 조회 (종료된 시즌만)
     * - 시즌 번호 내림차순 정렬
     * - 커서 기반 페이지네이션
     */
    override fun findHistoryByUserId(userId: Long, cursor: Long?, size: Int): List<LeagueParticipant> {
        val query = queryFactory
            .selectFrom(leagueParticipant)
            .join(leagueParticipant.leagueSession, leagueSession).fetchJoin()
            .join(leagueSession.tier).fetchJoin()
            .where(
                leagueParticipant.user.id.eq(userId),
                leagueParticipant.isBot.isFalse,
                leagueSession.isActive.isFalse
            )
            .orderBy(leagueSession.id.desc(), leagueParticipant.id.desc())
            .limit(size + 1L)

        cursor?.let {
            // Existing clients send a participant ID. Resolve the other sort key within this user's history.
            val last = QLeagueParticipant("lastParticipant")
            val lastSession = JPAExpressions.select(last.leagueSession.id).from(last)
                .where(last.id.eq(it), last.user.id.eq(userId))
            query.where(leagueSession.id.lt(lastSession)
                .or(leagueSession.id.eq(lastSession).and(leagueParticipant.id.lt(it))))
        }

        return query.fetch()
    }

    override fun countBySessionIds(sessionIds: Collection<Long>): Map<Long, Int> {
        if (sessionIds.isEmpty()) return emptyMap()
        val sessionId = leagueParticipant.leagueSession.id
        val count = leagueParticipant.id.count()
        return queryFactory.select(sessionId, count).from(leagueParticipant)
            .where(sessionId.`in`(sessionIds))
            .groupBy(sessionId)
            .fetch()
            .associate { it[sessionId]!! to it[count]!!.toInt() }
    }

    /**
     * 특정 슬롯의 업데이트 대상 봇 조회
     * - 해당 시즌의 봇
     * - 해당 슬롯에 배정된 봇
     * - 오늘 아직 업데이트되지 않은 봇
     */
    override fun findBotsToUpdateBySlot(seasonId: Long, slot: Int, today: LocalDate): List<LeagueParticipant> {
        return queryFactory
            .selectFrom(leagueParticipant)
            .where(
                leagueParticipant.leagueSession.id.eq(seasonId),
                leagueParticipant.isBot.isTrue,
                leagueParticipant.scheduledUpdateSlot.eq(slot),
                leagueParticipant.lastBotUpdateDate.isNull
                    .or(leagueParticipant.lastBotUpdateDate.ne(today))
            )
            .fetch()
    }

    override fun findAllBySessionIdWithUser(sessionId: Long): List<LeagueParticipant> {
        return queryFactory.selectFrom(leagueParticipant)
            .leftJoin(leagueParticipant.user, user).fetchJoin()
            .where(leagueParticipant.leagueSession.id.eq(sessionId))
            .fetch()
    }
}

package com.example.running.domain.league.repository

import com.example.running.domain.league.entity.LeagueTier
import com.example.running.domain.league.entity.LeagueSession
import com.example.running.domain.league.entity.QLeagueSession.Companion.leagueSession
import com.example.running.domain.league.enums.LeagueSessionState
import com.querydsl.jpa.impl.JPAQueryFactory
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Lock
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param
import jakarta.persistence.LockModeType
import org.springframework.stereotype.Repository
import java.time.OffsetDateTime

@Repository
interface LeagueSessionRepository : JpaRepository<LeagueSession, Long>, QLeagueSessionRepository {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select session from LeagueSession session where session.id = :id")
    fun findForSettlement(@Param("id") id: Long): LeagueSession?

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select tier from LeagueTier tier where tier.id = :id")
    fun lockTier(@Param("id") id: Int): LeagueTier

    fun findByIsActiveTrue(): LeagueSession?

    fun findByTierIdAndState(tierId: Int, state: LeagueSessionState): LeagueSession?
}


interface QLeagueSessionRepository {
    fun findAllIdByStatus(state: LeagueSessionState, cursor: Long?, size: Long, endingBy: OffsetDateTime?): List<Long>
    fun findActiveByTierIdContaining(tierId: Int, now: OffsetDateTime): LeagueSession?
}


@Repository
class QLeagueSessionRepositoryImpl(
    private val queryFactory: JPAQueryFactory
): QLeagueSessionRepository {

    override fun findAllIdByStatus(state: LeagueSessionState, cursor: Long?, size: Long, endingBy: OffsetDateTime?): List<Long> {
        return queryFactory.select(leagueSession.id)
            .from(leagueSession)
            .where(
                leagueSession.state.eq(state),
                cursor?.let { leagueSession.id.gt(it) },
                endingBy?.let { leagueSession.endDatetime.loe(it) }
            )
            .orderBy(leagueSession.id.asc())
            .limit(size)
            .fetch()
    }

    override fun findActiveByTierIdContaining(tierId: Int, now: OffsetDateTime): LeagueSession? {
        return queryFactory.selectFrom(leagueSession)
            .where(
                leagueSession.tier.id.eq(tierId),
                leagueSession.state.eq(LeagueSessionState.ACTIVE),
                leagueSession.startDatetime.loe(now),
                leagueSession.endDatetime.goe(now)
            )
            .orderBy(
                leagueSession.startDatetime.desc(),
                leagueSession.id.desc()
            )
            .fetchFirst()
    }
}

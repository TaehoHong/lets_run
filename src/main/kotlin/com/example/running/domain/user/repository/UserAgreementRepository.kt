package com.example.running.domain.user.repository

import com.example.running.domain.term.entity.QTerm.Companion.term
import com.example.running.domain.user.entity.QUserAgreement.Companion.userAgreement
import com.example.running.domain.user.entity.UserAgreement
import com.querydsl.jpa.impl.JPAQueryFactory
import jakarta.persistence.LockModeType
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.stereotype.Repository

interface UserAgreementRepository: JpaRepository<UserAgreement, Long>, QUserAgreementRepository {

}

interface QUserAgreementRepository {
    fun findAssignedByUserId(userId: Long, forUpdate: Boolean = false): List<UserAgreement>
    fun findAllIsAgreedByUserIdAndIsRequired(userId: Long, isRequired: Boolean): List<Boolean>
}

@Repository
class QUserAgreementRepositoryImpl(
    private val queryFactory: JPAQueryFactory,
): QUserAgreementRepository {

    override fun findAllIsAgreedByUserIdAndIsRequired(userId: Long, isRequired: Boolean): List<Boolean> {
        return queryFactory.select(userAgreement.isAgreed)
            .from(userAgreement)
            .innerJoin(userAgreement.term, term)
            .where(
                userAgreement.user.id.eq(userId),
                term.isRequired.eq(isRequired)
            ).fetch()
    }

    override fun findAssignedByUserId(userId: Long, forUpdate: Boolean): List<UserAgreement> {
        val query = queryFactory.selectFrom(userAgreement)
            .innerJoin(userAgreement.term, term).fetchJoin()
            .where(userAgreement.user.id.eq(userId))
            .orderBy(term.id.asc())
        if (forUpdate) {
            query.setLockMode(LockModeType.PESSIMISTIC_WRITE)
        }
        return query.fetch()
    }
}

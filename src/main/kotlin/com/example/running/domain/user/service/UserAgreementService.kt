package com.example.running.domain.user.service

import com.example.running.domain.term.service.TermDto
import com.example.running.domain.term.service.TermService
import com.example.running.domain.user.controller.dto.PatchUserAgreementRequests
import com.example.running.domain.user.entity.User
import com.example.running.domain.user.entity.UserAgreement
import com.example.running.domain.user.repository.UserAgreementRepository
import com.example.running.exception.ApiError
import com.example.running.exception.ApiException
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.security.MessageDigest
import java.util.HexFormat

data class AssignedTerms(val terms: List<TermDto>, val snapshot: String, val agreedTermIds: Set<Int>)

@Service
class UserAgreementService(
    private val userAgreementRepository: UserAgreementRepository,
    private val termService: TermService
) {


    @Transactional(rollbackFor = [Exception::class])
    fun createDefault(user: User) {
        termService.getAll(true)
            .map { term ->
                UserAgreement(
                    user = user,
                    term = term,
                    isAgreed = false
                )
            }.let {
                userAgreementRepository.saveAll(it)
            }
    }

    fun isAllTermsAgreed(userId: Long): Boolean {
        return userAgreementRepository.findAllIsAgreedByUserIdAndIsRequired(userId, true)
            .all { it }
    }

    fun getAssignedTerms(userId: Long): AssignedTerms =
        activeTerms(userId, userAgreementRepository.findAssignedByUserId(userId))

    @Transactional(rollbackFor = [Exception::class])
    fun patch(userId: Long, request: PatchUserAgreementRequests) {
        val decisions = mutableMapOf<Int, Boolean>()
        for (item in request.requests) {
            val id = item?.termId ?: throw ApiException(ApiError.INVALID_TERM_AGREEMENT)
            val agreed = item.isAgreed ?: throw ApiException(ApiError.INVALID_TERM_AGREEMENT)
            if (decisions.put(id, agreed) != null) {
                throw ApiException(ApiError.INVALID_TERM_AGREEMENT)
            }
        }

        val assigned = userAgreementRepository.findAssignedByUserId(userId, forUpdate = true)
        val current = activeTerms(userId, assigned)
        val currentIds = current.terms.map { it.id }.toSet()
        if (decisions.keys != currentIds ||
            (request.snapshot != null && request.snapshot != current.snapshot)
        ) {
            throw ApiException(ApiError.TERM_AGREEMENT_CHANGED)
        }
        if (currentIds.isEmpty() || current.terms.map { it.type }.toSet().size != current.terms.size) {
            // The consent screens can only display a single document per type.
            throw ApiException(ApiError.TERM_AGREEMENT_UNAVAILABLE)
        }
        if (assigned.any { !it.term.isEnabled && it.term.isRequired && !it.isAgreed }) {
            // Token issuance still checks all assigned required agreements.
            throw ApiException(ApiError.TERM_AGREEMENT_UNAVAILABLE)
        }
        if (current.agreedTermIds.any { decisions[it] == false }) {
            throw ApiException(ApiError.TERM_AGREEMENT_STATE_CHANGED)
        }
        if (current.terms.any { it.isRequired && decisions[it.id] != true }) {
            throw ApiException(ApiError.INVALID_TERM_AGREEMENT)
        }

        assigned.filter { it.term.isEnabled && !it.isAgreed && decisions[it.term.id] == true }
            .forEach { it.agree() }
    }

    private fun activeTerms(userId: Long, assigned: List<UserAgreement>): AssignedTerms {
        val active = assigned.filter { it.term.isEnabled }
        val terms = active.map { TermDto(it.term) }
        val canonical = buildString {
            append(userId).append('|')
            for (term in terms) {
                append(term.id).append('|').append(term.type.name).append('|').append(term.isRequired).append('|')
                append(term.version.length).append(':').append(term.version)
                append(term.link.length).append(':').append(term.link)
            }
        }
        val digest = MessageDigest.getInstance("SHA-256").digest(canonical.toByteArray(Charsets.UTF_8))
        val agreedTermIds = active.filter { it.isAgreed }.map { it.term.id }.toSet()
        return AssignedTerms(terms, HexFormat.of().formatHex(digest), agreedTermIds)
    }
}

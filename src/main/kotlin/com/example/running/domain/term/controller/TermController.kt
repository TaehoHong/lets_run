package com.example.running.domain.term.controller

import com.example.running.domain.term.controller.dto.TermResponse
import com.example.running.domain.term.controller.dto.TermResponses
import com.example.running.domain.term.service.TermService
import com.example.running.domain.user.service.UserAgreementService
import com.example.running.helper.authenticateWithUser
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController

@RequestMapping("/api/v1/terms")
@RestController
class TermController(
    private val termService: TermService,
    private val userAgreementService: UserAgreementService
) {

    @GetMapping
    fun findAll(@RequestParam(defaultValue = "false") catalog: Boolean): TermResponses = authenticateWithUser { userId ->
        val assignment = if (catalog) null else userAgreementService.getAssignedTerms(userId)
        val terms = assignment?.terms ?: termService.getAllTermDto()
        TermResponses(terms.map {
            TermResponse(
                id = it.id,
                type = it.type,
                link = it.link,
                isRequired = it.isRequired,
                isAgreed = assignment?.agreedTermIds?.contains(it.id)
            )
        }, assignment?.snapshot)
    }
}

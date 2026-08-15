package kr.co.mate.mate_api.adapter.input.web.companyprofile.request

import io.swagger.v3.oas.annotations.media.Schema
import jakarta.validation.Valid
import jakarta.validation.constraints.NotNull
import jakarta.validation.constraints.Positive
import jakarta.validation.constraints.Size
import kr.co.mate.mate_api.domain.companyprofile.proposal.CompanyProfileProposalDecision
import java.util.UUID

/** proposal item batch decision 요청이며 item optimistic version을 전달한다. */
data class CompanyProfileProposalDecisionRequest(
    @field:Schema(description = "한 transaction에서 결정할 1..100개 proposal item")
    @field:Valid
    @field:Size(min = 1, max = 100)
    val items: List<CompanyProfileProposalItemDecisionRequest>,
)

/** 한 proposal item의 결정과 item optimistic version을 전달한다. */
data class CompanyProfileProposalItemDecisionRequest(
    @field:NotNull
    val itemId: UUID,
    @field:NotNull
    val decision: CompanyProfileProposalDecision,
    @field:Schema(description = "target version이 아닌 proposal item 자체의 현재 version", example = "1")
    @field:Positive
    val expectedVersion: Long,
)

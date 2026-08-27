package kr.co.mate.mate_api.adapter.input.web.companyregistrationdispute.request

import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.NotNull
import jakarta.validation.constraints.Positive
import jakarta.validation.constraints.Size
import kr.co.mate.mate_api.application.port.input.companyregistrationdispute.CompanyRegistrationDisputeDecisionCommand
import kr.co.mate.mate_api.domain.companyregistrationdispute.CompanyRegistrationDisputeDecision
import kr.co.mate.mate_api.global.security.AdminRequestActor
import java.util.UUID

/** 운영 판정과 중복 요청 식별값, 화면에서 본 사건 버전을 받는다. */
data class CompanyRegistrationDisputeDecisionRequest(
    @field:Positive val expectedRevision: Long,
    @field:NotNull val idempotencyKey: UUID,
    @field:NotNull val decision: CompanyRegistrationDisputeDecision,
    @field:NotBlank @field:Size(max = 1000) val decisionReason: String,
    @field:NotBlank @field:Size(max = 1000) val userResponse: String,
) {
    fun toCommand(
        caseId: Long,
        actor: AdminRequestActor,
    ) = CompanyRegistrationDisputeDecisionCommand(
        caseId,
        expectedRevision,
        idempotencyKey,
        decision,
        decisionReason,
        userResponse,
        actor.principal,
        actor.operatorId,
    )
}

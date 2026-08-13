package kr.co.mate.mate_api.adapter.input.web.companyregistration

import kr.co.mate.mate_api.adapter.input.web.companyregistration.response.CompanyRegistrationProposalResponse
import kr.co.mate.mate_api.adapter.input.web.companyregistration.response.toResponse
import kr.co.mate.mate_api.application.port.input.auth.AccountPrincipal
import kr.co.mate.mate_api.application.port.input.companyregistration.GetCompanyRegistrationProposalQuery
import kr.co.mate.mate_api.application.port.input.companyregistration.GetCompanyRegistrationProposalUseCase
import kr.co.mate.mate_api.global.common.CommonResponse
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController
import java.util.UUID

/** ACTIVE JWT Account 소유의 현재 회사 등록 제안 한 건만 반환하는 가입 화면 API다. */
@RestController
@RequestMapping("/api/v1/company-registration-proposals")
class CompanyRegistrationProposalController(
    private val getUseCase: GetCompanyRegistrationProposalUseCase,
) {
    /** principal Account 소유의 현재 제안을 조회하며 request Account ID는 받지 않는다. */
    @GetMapping("/{proposalId}", produces = [MediaType.APPLICATION_JSON_VALUE])
    fun get(
        @AuthenticationPrincipal principal: AccountPrincipal,
        @PathVariable proposalId: UUID,
    ): ResponseEntity<CommonResponse<CompanyRegistrationProposalResponse>> {
        val result = getUseCase.get(GetCompanyRegistrationProposalQuery(principal.accountId, proposalId))
        return ResponseEntity.ok(CommonResponse.success(result.toResponse()))
    }
}

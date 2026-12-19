package kr.co.mate.mate_api.adapter.input.web.companyregistration

import jakarta.validation.Valid
import kr.co.mate.mate_api.adapter.input.web.companyregistration.request.CreateCompanyRegistrationRequest
import kr.co.mate.mate_api.adapter.input.web.companyregistration.response.CompanyRegistrationResponse
import kr.co.mate.mate_api.adapter.input.web.companyregistration.response.toResponse
import kr.co.mate.mate_api.application.port.input.auth.AccountPrincipal
import kr.co.mate.mate_api.application.port.input.companyregistration.RegisterVerifiedCompanyCommand
import kr.co.mate.mate_api.application.port.input.companyregistration.RegisterVerifiedCompanyUseCase
import kr.co.mate.mate_api.global.common.CommonResponse
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestHeader
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController
import java.util.UUID

/** ACTIVE JWT Account가 현재 공식 proposal을 회사와 최초 ADMIN membership으로 확정하는 API다. */
@RestController
@RequestMapping("/api/v1/company-registrations")
class CompanyRegistrationController(
    private val registerUseCase: RegisterVerifiedCompanyUseCase,
) {
    /** 증명서 기본정보는 받지 않고 persistence가 잠근 동일 OCR revision의 공식 snapshot만 사용한다. */
    @PostMapping(consumes = [MediaType.APPLICATION_JSON_VALUE], produces = [MediaType.APPLICATION_JSON_VALUE])
    fun register(
        @AuthenticationPrincipal principal: AccountPrincipal,
        @RequestHeader("Idempotency-Key") idempotencyKey: UUID,
        @Valid @RequestBody request: CreateCompanyRegistrationRequest,
    ): ResponseEntity<CommonResponse<CompanyRegistrationResponse>> {
        val result =
            registerUseCase.register(
                RegisterVerifiedCompanyCommand(
                    accountId = principal.accountId,
                    idempotencyKey = idempotencyKey,
                    proposalId = request.proposalId,
                    proposalRevision = request.revision,
                    documentId = request.documentId,
                    versionId = request.versionId,
                    telephoneNumber = request.telephoneNumber,
                    primaryIndustryCode = request.primaryIndustryCode,
                    preferredBidNoticeAmountRange = request.preferredBidNoticeAmountRange,
                    representative = request.representative,
                    verifyCurrentCompanyId = request.verifyCurrentCompanyId,
                    positionName = request.positionName,
                    conflictChoice = request.conflictChoice,
                    businessNumberCorrectionChoice = request.businessNumberCorrectionChoice,
                    manualProfile = request.manualProfile?.toDomain(),
                    industryCodes = request.industryCodes,
                ),
            )
        return ResponseEntity.status(HttpStatus.CREATED).body(CommonResponse.success(result.toResponse()))
    }
}

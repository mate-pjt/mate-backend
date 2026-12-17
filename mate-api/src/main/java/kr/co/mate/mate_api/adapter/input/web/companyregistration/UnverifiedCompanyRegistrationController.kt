package kr.co.mate.mate_api.adapter.input.web.companyregistration

import jakarta.validation.Valid
import kr.co.mate.mate_api.adapter.input.web.companyregistration.request.CreateUnverifiedCompanyRegistrationRequest
import kr.co.mate.mate_api.adapter.input.web.companyregistration.response.UnverifiedCompanyRegistrationResponse
import kr.co.mate.mate_api.adapter.input.web.companyregistration.response.toResponse
import kr.co.mate.mate_api.application.port.input.auth.AccountPrincipal
import kr.co.mate.mate_api.application.port.input.companyregistration.RegisterUnverifiedCompanyCommand
import kr.co.mate.mate_api.application.port.input.companyregistration.RegisterUnverifiedCompanyUseCase
import kr.co.mate.mate_api.global.common.CommonResponse
import org.springframework.http.CacheControl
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

/** 완료된 사업자번호 연결을 미인증 회사와 최초 ADMIN으로 확정한다. */
@RestController
@RequestMapping("/api/v1/unverified-company-registrations")
class UnverifiedCompanyRegistrationController(
    private val registerUseCase: RegisterUnverifiedCompanyUseCase,
) {
    @PostMapping(consumes = [MediaType.APPLICATION_JSON_VALUE], produces = [MediaType.APPLICATION_JSON_VALUE])
    fun register(
        @AuthenticationPrincipal principal: AccountPrincipal,
        @RequestHeader("Idempotency-Key") idempotencyKey: UUID,
        @Valid @RequestBody request: CreateUnverifiedCompanyRegistrationRequest,
    ): ResponseEntity<CommonResponse<UnverifiedCompanyRegistrationResponse>> {
        val result =
            registerUseCase.register(
                RegisterUnverifiedCompanyCommand(
                    accountId = principal.accountId,
                    idempotencyKey = idempotencyKey,
                    connectionId = request.connectionId,
                    preferredBidNoticeAmountRange = request.preferredBidNoticeAmountRange,
                    representative = request.representative,
                    positionName = request.positionName,
                    manualProfile = request.manualProfile?.toDomain(),
                    primaryIndustryCode = request.primaryIndustryCode,
                    industryCodes = request.industryCodes,
                ),
            )
        return ResponseEntity
            .status(HttpStatus.CREATED)
            .cacheControl(CacheControl.noStore())
            .body(CommonResponse.success(result.toResponse()))
    }
}

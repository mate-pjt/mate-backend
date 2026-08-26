package kr.co.mate.mate_api.adapter.input.web.companymembership.membershiprequest

import jakarta.validation.Valid
import jakarta.validation.constraints.Positive
import kr.co.mate.mate_api.adapter.input.web.companymembership.membershiprequest.request.ApproveCompanyMembershipRequestRequest
import kr.co.mate.mate_api.adapter.input.web.companymembership.membershiprequest.request.CreateCompanyMembershipRequestRequest
import kr.co.mate.mate_api.adapter.input.web.companymembership.membershiprequest.request.RejectCompanyMembershipRequestRequest
import kr.co.mate.mate_api.adapter.input.web.companymembership.membershiprequest.response.CompanyMembershipApplicationContextResponse
import kr.co.mate.mate_api.adapter.input.web.companymembership.membershiprequest.response.CompanyMembershipRequestResponse
import kr.co.mate.mate_api.adapter.input.web.companymembership.membershiprequest.response.CompanyMembershipRequestReviewPageResponse
import kr.co.mate.mate_api.adapter.input.web.companymembership.membershiprequest.response.CompanyMembershipRequestReviewResponse
import kr.co.mate.mate_api.adapter.input.web.companymembership.membershiprequest.response.toResponse
import kr.co.mate.mate_api.application.port.input.auth.AccountPrincipal
import kr.co.mate.mate_api.application.port.input.companymembership.membershiprequest.ApproveCompanyMembershipRequestCommand
import kr.co.mate.mate_api.application.port.input.companymembership.membershiprequest.CancelCompanyMembershipRequestCommand
import kr.co.mate.mate_api.application.port.input.companymembership.membershiprequest.CompanyMembershipApplicationContextQuery
import kr.co.mate.mate_api.application.port.input.companymembership.membershiprequest.CompanyMembershipApplicationContextUseCase
import kr.co.mate.mate_api.application.port.input.companymembership.membershiprequest.CompanyMembershipRequestCommandUseCase
import kr.co.mate.mate_api.application.port.input.companymembership.membershiprequest.CompanyMembershipRequestDecisionUseCase
import kr.co.mate.mate_api.application.port.input.companymembership.membershiprequest.CompanyMembershipRequestReviewDetailQuery
import kr.co.mate.mate_api.application.port.input.companymembership.membershiprequest.CompanyMembershipRequestReviewDetailUseCase
import kr.co.mate.mate_api.application.port.input.companymembership.membershiprequest.CompanyMembershipRequestReviewPageQuery
import kr.co.mate.mate_api.application.port.input.companymembership.membershiprequest.CompanyMembershipRequestReviewQueryUseCase
import kr.co.mate.mate_api.application.port.input.companymembership.membershiprequest.CreateCompanyMembershipRequestCommand
import kr.co.mate.mate_api.application.port.input.companymembership.membershiprequest.MyCompanyMembershipRequestQuery
import kr.co.mate.mate_api.application.port.input.companymembership.membershiprequest.MyCompanyMembershipRequestQueryUseCase
import kr.co.mate.mate_api.application.port.input.companymembership.membershiprequest.RejectCompanyMembershipRequestCommand
import kr.co.mate.mate_api.global.common.CommonResponse
import org.springframework.http.CacheControl
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.validation.annotation.Validated
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController

/** 가입 사용자의 신청과 회사 승인권자의 검토·승인·거절 HTTP 계약을 제공한다. */
@Validated
@RestController
class CompanyMembershipRequestController(
    private val contextUseCase: CompanyMembershipApplicationContextUseCase,
    private val commandUseCase: CompanyMembershipRequestCommandUseCase,
    private val myQueryUseCase: MyCompanyMembershipRequestQueryUseCase,
    private val reviewQueryUseCase: CompanyMembershipRequestReviewQueryUseCase,
    private val reviewDetailUseCase: CompanyMembershipRequestReviewDetailUseCase,
    private val decisionUseCase: CompanyMembershipRequestDecisionUseCase,
) {
    @GetMapping(
        "/api/v1/companies/{companyId}/membership-application-context",
        produces = [MediaType.APPLICATION_JSON_VALUE],
    )
    fun context(
        @AuthenticationPrincipal principal: AccountPrincipal,
        @PathVariable @Positive companyId: Long,
    ): ResponseEntity<CommonResponse<CompanyMembershipApplicationContextResponse>> =
        ok(contextUseCase.get(CompanyMembershipApplicationContextQuery(principal.accountId, companyId)).toResponse())

    @PostMapping(
        "/api/v1/company-membership-requests",
        consumes = [MediaType.APPLICATION_JSON_VALUE],
        produces = [MediaType.APPLICATION_JSON_VALUE],
    )
    fun create(
        @AuthenticationPrincipal principal: AccountPrincipal,
        @Valid @RequestBody request: CreateCompanyMembershipRequestRequest,
    ): ResponseEntity<CommonResponse<CompanyMembershipRequestResponse>> =
        ResponseEntity
            .status(HttpStatus.CREATED)
            .cacheControl(CacheControl.noStore())
            .body(
                CommonResponse.success(
                    commandUseCase
                        .create(
                            CreateCompanyMembershipRequestCommand(
                                principal.accountId,
                                request.companyId,
                                request.representative,
                                request.positionId,
                                request.proposedPositionName,
                                request.message,
                            ),
                        ).toResponse(),
                ),
            )

    @GetMapping("/api/v1/company-membership-requests/me", produces = [MediaType.APPLICATION_JSON_VALUE])
    fun mine(
        @AuthenticationPrincipal principal: AccountPrincipal,
    ): ResponseEntity<CommonResponse<CompanyMembershipRequestResponse>> =
        ok(myQueryUseCase.get(MyCompanyMembershipRequestQuery(principal.accountId)).toResponse())

    @DeleteMapping(
        "/api/v1/company-membership-requests/{requestId}",
        produces = [MediaType.APPLICATION_JSON_VALUE],
    )
    fun cancel(
        @AuthenticationPrincipal principal: AccountPrincipal,
        @PathVariable @Positive requestId: Long,
        @RequestParam @Positive expectedVersion: Long,
    ): ResponseEntity<CommonResponse<CompanyMembershipRequestResponse>> =
        ok(commandUseCase.cancel(CancelCompanyMembershipRequestCommand(principal.accountId, requestId, expectedVersion)).toResponse())

    @GetMapping(
        "/api/v1/companies/{companyId}/membership-requests",
        produces = [MediaType.APPLICATION_JSON_VALUE],
    )
    fun pendingRequests(
        @AuthenticationPrincipal principal: AccountPrincipal,
        @PathVariable @Positive companyId: Long,
        @RequestParam(defaultValue = "0") page: Int,
        @RequestParam(defaultValue = "20") size: Int,
    ): ResponseEntity<CommonResponse<CompanyMembershipRequestReviewPageResponse>> =
        ok(reviewQueryUseCase.findPage(CompanyMembershipRequestReviewPageQuery(principal.accountId, companyId, page, size)).toResponse())

    @GetMapping(
        "/api/v1/companies/{companyId}/membership-requests/{requestId}",
        produces = [MediaType.APPLICATION_JSON_VALUE],
    )
    fun pendingRequest(
        @AuthenticationPrincipal principal: AccountPrincipal,
        @PathVariable @Positive companyId: Long,
        @PathVariable @Positive requestId: Long,
    ): ResponseEntity<CommonResponse<CompanyMembershipRequestReviewResponse>> =
        ok(reviewDetailUseCase.get(CompanyMembershipRequestReviewDetailQuery(principal.accountId, companyId, requestId)).toResponse())

    @PostMapping(
        "/api/v1/companies/{companyId}/membership-requests/{requestId}/approval",
        consumes = [MediaType.APPLICATION_JSON_VALUE],
        produces = [MediaType.APPLICATION_JSON_VALUE],
    )
    fun approve(
        @AuthenticationPrincipal principal: AccountPrincipal,
        @PathVariable @Positive companyId: Long,
        @PathVariable @Positive requestId: Long,
        @Valid @RequestBody request: ApproveCompanyMembershipRequestRequest,
    ): ResponseEntity<CommonResponse<CompanyMembershipRequestReviewResponse>> =
        ok(
            decisionUseCase
                .approve(
                    ApproveCompanyMembershipRequestCommand(
                        principal.accountId,
                        companyId,
                        requestId,
                        request.expectedVersion,
                        request.representative,
                        request.positionId,
                        request.positionName,
                        request.preset,
                        request.extraPermissionCodes,
                    ),
                ).toResponse(),
        )

    @PostMapping(
        "/api/v1/companies/{companyId}/membership-requests/{requestId}/rejection",
        consumes = [MediaType.APPLICATION_JSON_VALUE],
        produces = [MediaType.APPLICATION_JSON_VALUE],
    )
    fun reject(
        @AuthenticationPrincipal principal: AccountPrincipal,
        @PathVariable @Positive companyId: Long,
        @PathVariable @Positive requestId: Long,
        @Valid @RequestBody request: RejectCompanyMembershipRequestRequest,
    ): ResponseEntity<CommonResponse<CompanyMembershipRequestReviewResponse>> =
        ok(
            decisionUseCase
                .reject(
                    RejectCompanyMembershipRequestCommand(
                        principal.accountId,
                        companyId,
                        requestId,
                        request.expectedVersion,
                        request.reason,
                    ),
                ).toResponse(),
        )

    private fun <T> ok(body: T): ResponseEntity<CommonResponse<T>> =
        ResponseEntity
            .ok()
            .cacheControl(CacheControl.noStore())
            .body(CommonResponse.success(body))
}

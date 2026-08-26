package kr.co.mate.mate_api.adapter.input.web.companymembership.membershipinvitation

import jakarta.validation.Valid
import jakarta.validation.constraints.Positive
import kr.co.mate.mate_api.adapter.input.web.companymembership.membershipinvitation.request.CreateCompanyMembershipInvitationRequest
import kr.co.mate.mate_api.adapter.input.web.companymembership.membershipinvitation.request.DecideCompanyMembershipInvitationRequest
import kr.co.mate.mate_api.adapter.input.web.companymembership.membershipinvitation.request.PreviewCompanyMembershipInvitationRequest
import kr.co.mate.mate_api.adapter.input.web.companymembership.membershipinvitation.request.ResendCompanyMembershipInvitationRequest
import kr.co.mate.mate_api.adapter.input.web.companymembership.membershipinvitation.request.UpdateCompanyMembershipInvitationRequest
import kr.co.mate.mate_api.adapter.input.web.companymembership.membershipinvitation.response.CompanyMembershipInvitationAcceptedResponse
import kr.co.mate.mate_api.adapter.input.web.companymembership.membershipinvitation.response.CompanyMembershipInvitationContextResponse
import kr.co.mate.mate_api.adapter.input.web.companymembership.membershipinvitation.response.CompanyMembershipInvitationPageResponse
import kr.co.mate.mate_api.adapter.input.web.companymembership.membershipinvitation.response.CompanyMembershipInvitationResponse
import kr.co.mate.mate_api.adapter.input.web.companymembership.membershipinvitation.response.toResponse
import kr.co.mate.mate_api.application.port.input.auth.AccountPrincipal
import kr.co.mate.mate_api.application.port.input.companymembership.membershipinvitation.AcceptCompanyMembershipInvitationCommand
import kr.co.mate.mate_api.application.port.input.companymembership.membershipinvitation.CancelCompanyMembershipInvitationCommand
import kr.co.mate.mate_api.application.port.input.companymembership.membershipinvitation.CompanyMembershipInvitationAcceptanceUseCase
import kr.co.mate.mate_api.application.port.input.companymembership.membershipinvitation.CompanyMembershipInvitationCompanyDetailQuery
import kr.co.mate.mate_api.application.port.input.companymembership.membershipinvitation.CompanyMembershipInvitationCompanyDetailUseCase
import kr.co.mate.mate_api.application.port.input.companymembership.membershipinvitation.CompanyMembershipInvitationCompanyPageQuery
import kr.co.mate.mate_api.application.port.input.companymembership.membershipinvitation.CompanyMembershipInvitationCompanyQueryUseCase
import kr.co.mate.mate_api.application.port.input.companymembership.membershipinvitation.CompanyMembershipInvitationManagementUseCase
import kr.co.mate.mate_api.application.port.input.companymembership.membershipinvitation.CompanyMembershipInvitationPreviewUseCase
import kr.co.mate.mate_api.application.port.input.companymembership.membershipinvitation.CreateCompanyMembershipInvitationCommand
import kr.co.mate.mate_api.application.port.input.companymembership.membershipinvitation.DeclineCompanyMembershipInvitationCommand
import kr.co.mate.mate_api.application.port.input.companymembership.membershipinvitation.PreviewCompanyMembershipInvitationCommand
import kr.co.mate.mate_api.application.port.input.companymembership.membershipinvitation.ResendCompanyMembershipInvitationCommand
import kr.co.mate.mate_api.application.port.input.companymembership.membershipinvitation.ResumeCompanyMembershipInvitationCommand
import kr.co.mate.mate_api.application.port.input.companymembership.membershipinvitation.UpdateCompanyMembershipInvitationCommand
import kr.co.mate.mate_api.global.common.CommonResponse
import org.springframework.http.CacheControl
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.validation.annotation.Validated
import org.springframework.web.bind.annotation.CookieValue
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PatchMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController

/** 회사 관리 화면의 초대 작업과 메일 링크 확인을 로그인 뒤 수락·거절까지 연결한다. */
@Validated
@RestController
class CompanyMembershipInvitationController(
    private val queryUseCase: CompanyMembershipInvitationCompanyQueryUseCase,
    private val detailUseCase: CompanyMembershipInvitationCompanyDetailUseCase,
    private val managementUseCase: CompanyMembershipInvitationManagementUseCase,
    private val previewUseCase: CompanyMembershipInvitationPreviewUseCase,
    private val acceptanceUseCase: CompanyMembershipInvitationAcceptanceUseCase,
    private val cookieWriter: CompanyMembershipInvitationHandoffCookieWriter,
) {
    @GetMapping("/api/v1/companies/{companyId}/membership-invitations", produces = [MediaType.APPLICATION_JSON_VALUE])
    fun findPage(
        @AuthenticationPrincipal principal: AccountPrincipal,
        @PathVariable @Positive companyId: Long,
        @RequestParam(defaultValue = "0") page: Int,
        @RequestParam(defaultValue = "20") size: Int,
    ): ResponseEntity<CommonResponse<CompanyMembershipInvitationPageResponse>> =
        ok(queryUseCase.findPage(CompanyMembershipInvitationCompanyPageQuery(principal.accountId, companyId, page, size)).toResponse())

    @GetMapping(
        "/api/v1/companies/{companyId}/membership-invitations/{invitationId}",
        produces = [MediaType.APPLICATION_JSON_VALUE],
    )
    fun get(
        @AuthenticationPrincipal principal: AccountPrincipal,
        @PathVariable @Positive companyId: Long,
        @PathVariable @Positive invitationId: Long,
    ): ResponseEntity<CommonResponse<CompanyMembershipInvitationResponse>> =
        ok(detailUseCase.get(CompanyMembershipInvitationCompanyDetailQuery(principal.accountId, companyId, invitationId)).toResponse())

    @PostMapping(
        "/api/v1/companies/{companyId}/membership-invitations",
        consumes = [MediaType.APPLICATION_JSON_VALUE],
        produces = [MediaType.APPLICATION_JSON_VALUE],
    )
    fun create(
        @AuthenticationPrincipal principal: AccountPrincipal,
        @PathVariable @Positive companyId: Long,
        @Valid @RequestBody request: CreateCompanyMembershipInvitationRequest,
    ): ResponseEntity<CommonResponse<CompanyMembershipInvitationResponse>> =
        ResponseEntity
            .status(HttpStatus.CREATED)
            .cacheControl(CacheControl.noStore())
            .body(
                CommonResponse.success(
                    managementUseCase
                        .create(
                            CreateCompanyMembershipInvitationCommand(
                                principal.accountId,
                                companyId,
                                request.email,
                                request.inviteeDisplayName,
                                request.representative,
                                request.positionId,
                                request.proposedPositionName,
                                request.preset,
                                request.extraPermissionCodes,
                                request.message,
                            ),
                        ).toResponse(),
                ),
            )

    @PatchMapping(
        "/api/v1/companies/{companyId}/membership-invitations/{invitationId}",
        consumes = [MediaType.APPLICATION_JSON_VALUE],
        produces = [MediaType.APPLICATION_JSON_VALUE],
    )
    fun update(
        @AuthenticationPrincipal principal: AccountPrincipal,
        @PathVariable @Positive companyId: Long,
        @PathVariable @Positive invitationId: Long,
        @Valid @RequestBody request: UpdateCompanyMembershipInvitationRequest,
    ): ResponseEntity<CommonResponse<CompanyMembershipInvitationResponse>> =
        ok(
            managementUseCase
                .update(
                    UpdateCompanyMembershipInvitationCommand(
                        principal.accountId,
                        companyId,
                        invitationId,
                        request.expectedVersion,
                        request.inviteeDisplayName,
                        request.representative,
                        request.positionId,
                        request.proposedPositionName,
                        request.preset,
                        request.extraPermissionCodes,
                        request.message,
                    ),
                ).toResponse(),
        )

    @DeleteMapping(
        "/api/v1/companies/{companyId}/membership-invitations/{invitationId}",
        produces = [MediaType.APPLICATION_JSON_VALUE],
    )
    fun cancel(
        @AuthenticationPrincipal principal: AccountPrincipal,
        @PathVariable @Positive companyId: Long,
        @PathVariable @Positive invitationId: Long,
        @RequestParam @Positive expectedVersion: Long,
    ): ResponseEntity<CommonResponse<CompanyMembershipInvitationResponse>> =
        ok(
            managementUseCase
                .cancel(
                    CancelCompanyMembershipInvitationCommand(principal.accountId, companyId, invitationId, expectedVersion),
                ).toResponse(),
        )

    @PostMapping(
        "/api/v1/companies/{companyId}/membership-invitations/{invitationId}/resend",
        consumes = [MediaType.APPLICATION_JSON_VALUE],
        produces = [MediaType.APPLICATION_JSON_VALUE],
    )
    fun resend(
        @AuthenticationPrincipal principal: AccountPrincipal,
        @PathVariable @Positive companyId: Long,
        @PathVariable @Positive invitationId: Long,
        @Valid @RequestBody request: ResendCompanyMembershipInvitationRequest,
    ): ResponseEntity<CommonResponse<CompanyMembershipInvitationResponse>> =
        ok(
            managementUseCase
                .resend(
                    ResendCompanyMembershipInvitationCommand(principal.accountId, companyId, invitationId, request.expectedVersion),
                ).toResponse(),
        )

    @PostMapping(
        "/api/v1/company-membership-invitations/preview",
        consumes = [MediaType.APPLICATION_JSON_VALUE],
        produces = [MediaType.APPLICATION_JSON_VALUE],
    )
    fun preview(
        @Valid @RequestBody request: PreviewCompanyMembershipInvitationRequest,
    ): ResponseEntity<CommonResponse<CompanyMembershipInvitationContextResponse>> {
        val result = previewUseCase.preview(PreviewCompanyMembershipInvitationCommand(request.token))
        val cookie = cookieWriter.write(result.rawHandoff, result.handoffExpiresAt)
        return ResponseEntity
            .ok()
            .cacheControl(CacheControl.noStore())
            .apply { cookie?.let { header(HttpHeaders.SET_COOKIE, it.toString()) } }
            .body(CommonResponse.success(result.context.toResponse()))
    }

    @PostMapping("/api/v1/company-membership-invitations/resume", produces = [MediaType.APPLICATION_JSON_VALUE])
    fun resume(
        @AuthenticationPrincipal principal: AccountPrincipal,
        @CookieValue(name = CompanyMembershipInvitationHandoffCookieWriter.COOKIE_NAME, required = false) rawHandoff: String?,
    ): ResponseEntity<CommonResponse<CompanyMembershipInvitationContextResponse>> =
        ok(acceptanceUseCase.resume(ResumeCompanyMembershipInvitationCommand(principal.accountId, rawHandoff)).toResponse())

    @PostMapping(
        "/api/v1/company-membership-invitations/acceptance",
        consumes = [MediaType.APPLICATION_JSON_VALUE],
        produces = [MediaType.APPLICATION_JSON_VALUE],
    )
    fun accept(
        @AuthenticationPrincipal principal: AccountPrincipal,
        @CookieValue(name = CompanyMembershipInvitationHandoffCookieWriter.COOKIE_NAME, required = false) rawHandoff: String?,
        @Valid @RequestBody request: DecideCompanyMembershipInvitationRequest,
    ): ResponseEntity<CommonResponse<CompanyMembershipInvitationAcceptedResponse>> {
        val result =
            acceptanceUseCase.accept(
                AcceptCompanyMembershipInvitationCommand(principal.accountId, rawHandoff, request.expectedVersion),
            )
        return okAndClearCookie(result.toResponse())
    }

    @PostMapping(
        "/api/v1/company-membership-invitations/decline",
        consumes = [MediaType.APPLICATION_JSON_VALUE],
        produces = [MediaType.APPLICATION_JSON_VALUE],
    )
    fun decline(
        @AuthenticationPrincipal principal: AccountPrincipal,
        @CookieValue(name = CompanyMembershipInvitationHandoffCookieWriter.COOKIE_NAME, required = false) rawHandoff: String?,
        @Valid @RequestBody request: DecideCompanyMembershipInvitationRequest,
    ): ResponseEntity<CommonResponse<CompanyMembershipInvitationContextResponse>> {
        val result =
            acceptanceUseCase.decline(
                DeclineCompanyMembershipInvitationCommand(principal.accountId, rawHandoff, request.expectedVersion),
            )
        return okAndClearCookie(result.toResponse())
    }

    private fun <T> ok(body: T): ResponseEntity<CommonResponse<T>> =
        ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(CommonResponse.success(body))

    private fun <T> okAndClearCookie(body: T): ResponseEntity<CommonResponse<T>> =
        ResponseEntity
            .ok()
            .cacheControl(CacheControl.noStore())
            .header(HttpHeaders.SET_COOKIE, cookieWriter.clear().toString())
            .body(CommonResponse.success(body))
}

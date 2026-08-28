package kr.co.mate.mate_api.adapter.input.web.companymembership

import jakarta.validation.Valid
import jakarta.validation.constraints.Positive
import kr.co.mate.mate_api.adapter.input.web.companymembership.request.ChangeCompanyMembershipPermissionsRequest
import kr.co.mate.mate_api.adapter.input.web.companymembership.request.ChangeCompanyMembershipPositionRequest
import kr.co.mate.mate_api.adapter.input.web.companymembership.request.DemoteMyCompanyMembershipRequest
import kr.co.mate.mate_api.adapter.input.web.companymembership.request.EndMyCompanyMembershipRequest
import kr.co.mate.mate_api.adapter.input.web.companymembership.response.CompanyMembershipMutationResponse
import kr.co.mate.mate_api.adapter.input.web.companymembership.response.CompanyTeamMemberPageResponse
import kr.co.mate.mate_api.adapter.input.web.companymembership.response.CompanyTeamMemberResponse
import kr.co.mate.mate_api.adapter.input.web.companymembership.response.CurrentCompanyPermissionResponse
import kr.co.mate.mate_api.adapter.input.web.companymembership.response.toMutationResponse
import kr.co.mate.mate_api.adapter.input.web.companymembership.response.toResponse
import kr.co.mate.mate_api.application.port.input.auth.AccountPrincipal
import kr.co.mate.mate_api.application.port.input.companymembership.CompanyMembershipCommandUseCase
import kr.co.mate.mate_api.application.port.input.companymembership.CompanyMembershipLeaveCommand
import kr.co.mate.mate_api.application.port.input.companymembership.CompanyMembershipPermissionChangeCommand
import kr.co.mate.mate_api.application.port.input.companymembership.CompanyMembershipPositionChangeCommand
import kr.co.mate.mate_api.application.port.input.companymembership.CompanyMembershipRemoveCommand
import kr.co.mate.mate_api.application.port.input.companymembership.CompanyMembershipSelfDemotionCommand
import kr.co.mate.mate_api.application.port.input.companymembership.CompanyTeamMemberDetailQuery
import kr.co.mate.mate_api.application.port.input.companymembership.CompanyTeamMemberPageQuery
import kr.co.mate.mate_api.application.port.input.companymembership.CompanyTeamMemberQueryUseCase
import kr.co.mate.mate_api.application.port.input.companymembership.CurrentCompanyPermissionQuery
import kr.co.mate.mate_api.application.port.input.companymembership.CurrentCompanyPermissionQueryUseCase
import kr.co.mate.mate_api.global.common.CommonResponse
import org.springframework.http.CacheControl
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.validation.annotation.Validated
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PatchMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController

/** 본인 권한·팀원 조회와 membership 변경 정책을 HTTP 계약으로 연결한다. */
@Validated
@RestController
class CompanyMembershipController(
    private val teamQuery: CompanyTeamMemberQueryUseCase,
    private val commands: CompanyMembershipCommandUseCase,
    private val currentPermissions: CurrentCompanyPermissionQueryUseCase,
) {
    /** 현재 사용자의 실제 leaf permission을 화면 bootstrap 계약으로 반환한다. */
    @GetMapping(
        "/api/v1/companies/{companyId}/memberships/me",
        produces = [MediaType.APPLICATION_JSON_VALUE],
    )
    fun getCurrentPermissions(
        @AuthenticationPrincipal principal: AccountPrincipal,
        @PathVariable @Positive companyId: Long,
    ): ResponseEntity<CommonResponse<CurrentCompanyPermissionResponse>> =
        ok(currentPermissions.getCurrentPermissions(CurrentCompanyPermissionQuery(principal.accountId, companyId)).toResponse())

    @GetMapping("/api/v1/companies/{companyId}/members", produces = [MediaType.APPLICATION_JSON_VALUE])
    fun findMembers(
        @AuthenticationPrincipal principal: AccountPrincipal,
        @PathVariable @Positive companyId: Long,
        @RequestParam(defaultValue = "0") page: Int,
        @RequestParam(defaultValue = "20") size: Int,
    ): ResponseEntity<CommonResponse<CompanyTeamMemberPageResponse>> =
        ok(teamQuery.findPage(CompanyTeamMemberPageQuery(principal.accountId, companyId, page, size)).toResponse())

    @GetMapping(
        "/api/v1/companies/{companyId}/members/{membershipId}",
        produces = [MediaType.APPLICATION_JSON_VALUE],
    )
    fun getMember(
        @AuthenticationPrincipal principal: AccountPrincipal,
        @PathVariable @Positive companyId: Long,
        @PathVariable @Positive membershipId: Long,
    ): ResponseEntity<CommonResponse<CompanyTeamMemberResponse>> =
        ok(teamQuery.get(CompanyTeamMemberDetailQuery(principal.accountId, companyId, membershipId)).toResponse())

    @PatchMapping(
        "/api/v1/company-memberships/{membershipId}/permissions",
        consumes = [MediaType.APPLICATION_JSON_VALUE],
        produces = [MediaType.APPLICATION_JSON_VALUE],
    )
    fun changePermissions(
        @AuthenticationPrincipal principal: AccountPrincipal,
        @PathVariable @Positive membershipId: Long,
        @Valid @RequestBody request: ChangeCompanyMembershipPermissionsRequest,
    ): ResponseEntity<CommonResponse<CompanyMembershipMutationResponse>> =
        ok(
            commands
                .changePermissions(
                    CompanyMembershipPermissionChangeCommand(
                        principal.accountId,
                        membershipId,
                        request.expectedVersion,
                        request.permissionCodes,
                    ),
                ).toMutationResponse(),
        )

    @PatchMapping(
        "/api/v1/company-memberships/{membershipId}/position",
        consumes = [MediaType.APPLICATION_JSON_VALUE],
        produces = [MediaType.APPLICATION_JSON_VALUE],
    )
    fun changePosition(
        @AuthenticationPrincipal principal: AccountPrincipal,
        @PathVariable @Positive membershipId: Long,
        @Valid @RequestBody request: ChangeCompanyMembershipPositionRequest,
    ): ResponseEntity<CommonResponse<CompanyMembershipMutationResponse>> =
        ok(
            commands
                .changePosition(
                    CompanyMembershipPositionChangeCommand(
                        principal.accountId,
                        membershipId,
                        request.expectedVersion,
                        request.positionId,
                    ),
                ).toMutationResponse(),
        )

    @PostMapping(
        "/api/v1/company-memberships/{membershipId}/self-demotion",
        consumes = [MediaType.APPLICATION_JSON_VALUE],
        produces = [MediaType.APPLICATION_JSON_VALUE],
    )
    fun selfDemote(
        @AuthenticationPrincipal principal: AccountPrincipal,
        @PathVariable @Positive membershipId: Long,
        @Valid @RequestBody request: DemoteMyCompanyMembershipRequest,
    ): ResponseEntity<CommonResponse<CompanyMembershipMutationResponse>> =
        ok(
            commands
                .selfDemote(
                    CompanyMembershipSelfDemotionCommand(
                        principal.accountId,
                        membershipId,
                        request.expectedVersion,
                        request.permissionCodes,
                        request.positionId,
                    ),
                ).toMutationResponse(),
        )

    @DeleteMapping("/api/v1/company-memberships/{membershipId}", produces = [MediaType.APPLICATION_JSON_VALUE])
    fun remove(
        @AuthenticationPrincipal principal: AccountPrincipal,
        @PathVariable @Positive membershipId: Long,
        @RequestParam @Positive expectedVersion: Long,
    ): ResponseEntity<CommonResponse<CompanyMembershipMutationResponse>> =
        ok(commands.remove(CompanyMembershipRemoveCommand(principal.accountId, membershipId, expectedVersion)).toMutationResponse())

    @PostMapping(
        "/api/v1/company-memberships/{membershipId}/leave",
        consumes = [MediaType.APPLICATION_JSON_VALUE],
        produces = [MediaType.APPLICATION_JSON_VALUE],
    )
    fun leave(
        @AuthenticationPrincipal principal: AccountPrincipal,
        @PathVariable @Positive membershipId: Long,
        @Valid @RequestBody request: EndMyCompanyMembershipRequest,
    ): ResponseEntity<CommonResponse<CompanyMembershipMutationResponse>> =
        ok(commands.leave(CompanyMembershipLeaveCommand(principal.accountId, membershipId, request.expectedVersion)).toMutationResponse())

    private fun <T> ok(body: T): ResponseEntity<CommonResponse<T>> =
        ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(CommonResponse.success(body))
}

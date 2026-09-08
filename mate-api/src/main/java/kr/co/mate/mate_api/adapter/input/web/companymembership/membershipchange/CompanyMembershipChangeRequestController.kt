package kr.co.mate.mate_api.adapter.input.web.companymembership.membershipchange

import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.responses.ApiResponse
import io.swagger.v3.oas.annotations.responses.ApiResponses
import jakarta.validation.Valid
import jakarta.validation.constraints.Max
import jakarta.validation.constraints.Min
import jakarta.validation.constraints.Positive
import kr.co.mate.mate_api.adapter.input.web.companymembership.membershipchange.request.CancelCompanyMembershipChangeRequest
import kr.co.mate.mate_api.adapter.input.web.companymembership.membershipchange.request.CreateCompanyMembershipChangeRequest
import kr.co.mate.mate_api.adapter.input.web.companymembership.membershipchange.request.DecideCompanyMembershipChangeRequest
import kr.co.mate.mate_api.adapter.input.web.companymembership.membershipchange.response.CompanyMembershipChangeRequestPageResponse
import kr.co.mate.mate_api.adapter.input.web.companymembership.membershipchange.response.CompanyMembershipChangeRequestResponse
import kr.co.mate.mate_api.adapter.input.web.companymembership.membershipchange.response.CreateCompanyMembershipChangeRequestResponse
import kr.co.mate.mate_api.adapter.input.web.companymembership.membershipchange.response.toResponse
import kr.co.mate.mate_api.application.port.input.auth.AccountPrincipal
import kr.co.mate.mate_api.application.port.input.companymembership.membershipchange.CancelCompanyMembershipChangeRequestCommand
import kr.co.mate.mate_api.application.port.input.companymembership.membershipchange.CancelCompanyMembershipChangeRequestUseCase
import kr.co.mate.mate_api.application.port.input.companymembership.membershipchange.CompanyMembershipChangeCreateOutcome
import kr.co.mate.mate_api.application.port.input.companymembership.membershipchange.CompanyMembershipChangeRequestsQuery
import kr.co.mate.mate_api.application.port.input.companymembership.membershipchange.CreateCompanyMembershipChangeRequestCommand
import kr.co.mate.mate_api.application.port.input.companymembership.membershipchange.CreateCompanyMembershipChangeRequestUseCase
import kr.co.mate.mate_api.application.port.input.companymembership.membershipchange.DecideCompanyMembershipChangeRequestCommand
import kr.co.mate.mate_api.application.port.input.companymembership.membershipchange.DecideCompanyMembershipChangeRequestUseCase
import kr.co.mate.mate_api.application.port.input.companymembership.membershipchange.GetCompanyMembershipChangeRequestQuery
import kr.co.mate.mate_api.application.port.input.companymembership.membershipchange.GetCompanyMembershipChangeRequestUseCase
import kr.co.mate.mate_api.application.port.input.companymembership.membershipchange.GetCompanyMembershipChangeRequestsUseCase
import kr.co.mate.mate_api.domain.companymembership.membershipchange.CompanyMembershipChangeRequestStatus
import kr.co.mate.mate_api.global.common.CommonResponse
import org.springframework.http.CacheControl
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.validation.annotation.Validated
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController

/** 인증 계정의 구성원 변경 요청을 HTTP 입력에 연결하고 민감한 응답의 저장을 금지한다. */
@Validated
@RestController
@ApiResponses(
    ApiResponse(responseCode = "400", description = "필수 입력, UUID, 양수 ID/version 또는 종류별 payload 오류"),
    ApiResponse(responseCode = "401", description = "인증 필요"),
    ApiResponse(responseCode = "403", description = "현재 행동 자격 없음"),
    ApiResponse(responseCode = "404", description = "대상 없음 또는 요청 조회 범위 밖(CMC001)"),
    ApiResponse(responseCode = "409", description = "요청 상태·version·대기 제안·key·무효 상태 충돌(CMC002~CMC007) 또는 소속 충돌·회사 변경 잠금"),
)
class CompanyMembershipChangeRequestController(
    private val creates: CreateCompanyMembershipChangeRequestUseCase,
    private val lists: GetCompanyMembershipChangeRequestsUseCase,
    private val details: GetCompanyMembershipChangeRequestUseCase,
    private val decisions: DecideCompanyMembershipChangeRequestUseCase,
    private val cancellations: CancelCompanyMembershipChangeRequestUseCase,
) {
    /**
     * @param principal 인증에서 확인한 실행 계정
     * @param membershipId 제안 대상의 양수 소속 ID. 회사는 서버에서 찾는다
     * @param request UUID key, 원 소속 version과 종류별 입력
     * @return 신규 생성 201, 재사용·동일 상태 200의 CommonResponse와 no-store
     */
    @Operation(summary = "기존 구성원 변경 요청 생성", description = "대기 요청과 실제 동일 소속을 outcome으로 구분합니다. 응답은 Cache-Control: no-store입니다.")
    @ApiResponse(responseCode = "201", description = "CREATED: 신규 요청")
    @ApiResponse(responseCode = "200", description = "REUSED: 기존 요청 또는 NO_CHANGE: 쓰지 않은 동일 소속")
    @PostMapping(
        "/api/v1/company-memberships/{membershipId}/change-requests",
        consumes = [MediaType.APPLICATION_JSON_VALUE],
        produces = [MediaType.APPLICATION_JSON_VALUE],
    )
    fun create(
        @AuthenticationPrincipal principal: AccountPrincipal,
        @PathVariable @Positive membershipId: Long,
        @Valid @RequestBody request: CreateCompanyMembershipChangeRequest,
    ): ResponseEntity<CommonResponse<CreateCompanyMembershipChangeRequestResponse>> {
        // 인증 계정과 검증된 입력을 회사 변경 요청 use case에 전달한다.
        val result =
            creates.create(
                CreateCompanyMembershipChangeRequestCommand(
                    principal.accountId,
                    membershipId,
                    request.expectedMembershipVersion,
                    request.requestKey,
                    request.kind,
                    request.positionId,
                    request.permissionCodes,
                ),
            )
        // 새 요청만 201로 구분하고 재사용·동일 상태는 200으로 응답한다.
        return ResponseEntity
            .status(
                if (result.outcome ==
                    CompanyMembershipChangeCreateOutcome.CREATED
                ) {
                    HttpStatus.CREATED
                } else {
                    HttpStatus.OK
                },
            ).cacheControl(CacheControl.noStore())
            .body(CommonResponse.success(result.toResponse()))
    }

    /**
     * @param principal 인증에서 확인한 실행 계정
     * @param companyId 조회할 회사의 양수 ID
     * @param page 0 기반 페이지
     * @param size 페이지 크기 1..100
     * @param status 선택할 실효 상태. null이면 모든 상태
     * @param membershipId 선택할 대상 소속. null이면 대상 필터 없음
     * @return createdAt DESC, id DESC로 정렬한 권한별 페이지와 no-store
     */
    @Operation(summary = "회사 변경 요청 목록", description = "권한과 실효 상태 필터 후 createdAt DESC, id DESC. Cache-Control: no-store.")
    @GetMapping("/api/v1/companies/{companyId}/membership-change-requests", produces = [MediaType.APPLICATION_JSON_VALUE])
    fun findCompanyPage(
        @AuthenticationPrincipal principal: AccountPrincipal,
        @PathVariable @Positive companyId: Long,
        @RequestParam(defaultValue = "0") @Min(0) page: Int,
        @RequestParam(defaultValue = "20") @Min(1) @Max(100) size: Int,
        @RequestParam(required = false) status: CompanyMembershipChangeRequestStatus?,
        @RequestParam(required = false) @Positive membershipId: Long?,
    ): ResponseEntity<CommonResponse<CompanyMembershipChangeRequestPageResponse>> =
        ok(
            lists
                .findCompanyPage(
                    CompanyMembershipChangeRequestsQuery(principal.accountId, companyId, membershipId, status, page, size),
                ).toResponse(),
        )

    /**
     * @param principal 인증에서 확인한 대상 계정
     * @param page 0 기반 페이지
     * @param size 페이지 크기 1..100
     * @param status 선택할 실효 상태. null이면 모든 상태
     * @return 본인 대상 요청을 createdAt DESC, id DESC로 정렬한 페이지와 no-store
     */
    @Operation(summary = "본인 대상 변경 요청 목록", description = "과거 소속 결과 포함. createdAt DESC, id DESC. Cache-Control: no-store.")
    @GetMapping("/api/v1/me/membership-change-requests", produces = [MediaType.APPLICATION_JSON_VALUE])
    fun findMyPage(
        @AuthenticationPrincipal principal: AccountPrincipal,
        @RequestParam(defaultValue = "0") @Min(0) page: Int,
        @RequestParam(defaultValue = "20") @Min(1) @Max(100) size: Int,
        @RequestParam(required = false) status: CompanyMembershipChangeRequestStatus?,
    ): ResponseEntity<CommonResponse<CompanyMembershipChangeRequestPageResponse>> =
        ok(
            lists
                .findMyPage(
                    CompanyMembershipChangeRequestsQuery(accountId = principal.accountId, status = status, page = page, size = size),
                ).toResponse(),
        )

    /**
     * @param principal 인증에서 확인한 조회 계정
     * @param changeRequestId 조회할 양수 요청 ID
     * @return 접근 가능한 요청 상세와 no-store. 범위 밖은 CMC001 HTTP 404
     */
    @Operation(summary = "변경 요청 상세", description = "조회 범위 밖과 없는 요청은 동일한 404입니다. Cache-Control: no-store.")
    @GetMapping("/api/v1/company-membership-change-requests/{changeRequestId}", produces = [MediaType.APPLICATION_JSON_VALUE])
    fun get(
        @AuthenticationPrincipal principal: AccountPrincipal,
        @PathVariable @Positive changeRequestId: Long,
    ): ResponseEntity<CommonResponse<CompanyMembershipChangeRequestResponse>> =
        ok(details.get(GetCompanyMembershipChangeRequestQuery(principal.accountId, changeRequestId)).toResponse())

    /**
     * @param principal 인증에서 확인한 결정 계정
     * @param changeRequestId 결정할 양수 요청 ID
     * @param request UUID key, 확인한 요청 version과 ACCEPT/REJECT
     * @return 결정 결과를 담은 HTTP 200과 no-store
     */
    @Operation(summary = "본인 변경 요청 수락 또는 거절", description = "Cache-Control: no-store. 요청 version과 UUID key를 전송합니다.")
    @PostMapping(
        "/api/v1/company-membership-change-requests/{changeRequestId}/decisions",
        consumes = [MediaType.APPLICATION_JSON_VALUE],
        produces = [MediaType.APPLICATION_JSON_VALUE],
    )
    fun decide(
        @AuthenticationPrincipal principal: AccountPrincipal,
        @PathVariable @Positive changeRequestId: Long,
        @Valid @RequestBody request: DecideCompanyMembershipChangeRequest,
    ): ResponseEntity<CommonResponse<CompanyMembershipChangeRequestResponse>> =
        ok(
            decisions
                .decide(
                    DecideCompanyMembershipChangeRequestCommand(
                        principal.accountId,
                        changeRequestId,
                        request.expectedRequestVersion,
                        request.requestKey,
                        request.decision,
                    ),
                ).toResponse(),
        )

    /**
     * @param principal 인증에서 확인한 담당 계정
     * @param changeRequestId 취소할 양수 요청 ID
     * @param request UUID key와 확인한 요청 version
     * @return 취소 결과를 담은 HTTP 200과 no-store
     */
    @Operation(summary = "회사 담당자의 변경 요청 취소", description = "Cache-Control: no-store. 요청 version과 UUID key를 전송합니다.")
    @PostMapping(
        "/api/v1/company-membership-change-requests/{changeRequestId}/cancellations",
        consumes = [MediaType.APPLICATION_JSON_VALUE],
        produces = [MediaType.APPLICATION_JSON_VALUE],
    )
    fun cancel(
        @AuthenticationPrincipal principal: AccountPrincipal,
        @PathVariable @Positive changeRequestId: Long,
        @Valid @RequestBody request: CancelCompanyMembershipChangeRequest,
    ): ResponseEntity<CommonResponse<CompanyMembershipChangeRequestResponse>> =
        ok(
            cancellations
                .cancel(
                    CancelCompanyMembershipChangeRequestCommand(
                        principal.accountId,
                        changeRequestId,
                        request.expectedRequestVersion,
                        request.requestKey,
                    ),
                ).toResponse(),
        )

    private fun <T> ok(body: T): ResponseEntity<CommonResponse<T>> =
        ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(CommonResponse.success(body))
}

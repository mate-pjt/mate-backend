package kr.co.mate.mate_api.adapter.input.web.companymembership

import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.responses.ApiResponse
import jakarta.validation.Valid
import jakarta.validation.constraints.Positive
import kr.co.mate.mate_api.adapter.input.web.companymembership.request.CreateCompanyPositionRequest
import kr.co.mate.mate_api.adapter.input.web.companymembership.request.RenameCompanyPositionRequest
import kr.co.mate.mate_api.adapter.input.web.companymembership.response.CompanyPositionResponse
import kr.co.mate.mate_api.adapter.input.web.companymembership.response.DeletedCompanyPositionResponse
import kr.co.mate.mate_api.adapter.input.web.companymembership.response.toResponse
import kr.co.mate.mate_api.application.port.input.auth.AccountPrincipal
import kr.co.mate.mate_api.application.port.input.companymembership.CreateCompanyPositionCommand
import kr.co.mate.mate_api.application.port.input.companymembership.CreateCompanyPositionUseCase
import kr.co.mate.mate_api.application.port.input.companymembership.DeleteCompanyPositionCommand
import kr.co.mate.mate_api.application.port.input.companymembership.DeleteCompanyPositionUseCase
import kr.co.mate.mate_api.application.port.input.companymembership.GetCompanyPositionsQuery
import kr.co.mate.mate_api.application.port.input.companymembership.GetCompanyPositionsUseCase
import kr.co.mate.mate_api.application.port.input.companymembership.RenameCompanyPositionCommand
import kr.co.mate.mate_api.application.port.input.companymembership.RenameCompanyPositionUseCase
import kr.co.mate.mate_api.global.common.CommonResponse
import org.springframework.http.CacheControl
import org.springframework.http.HttpStatus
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
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController

/** 회사 직급 목록과 custom position lifecycle만 노출한다. */
@Validated
@RestController
@RequestMapping("/api/v1/companies/{companyId}/positions")
class CompanyPositionController(
    private val getUseCase: GetCompanyPositionsUseCase,
    private val createUseCase: CreateCompanyPositionUseCase,
    private val renameUseCase: RenameCompanyPositionUseCase,
    private val deleteUseCase: DeleteCompanyPositionUseCase,
) {
    @GetMapping(produces = [MediaType.APPLICATION_JSON_VALUE])
    fun get(
        @AuthenticationPrincipal principal: AccountPrincipal,
        @PathVariable @Positive companyId: Long,
    ): ResponseEntity<CommonResponse<List<CompanyPositionResponse>>> =
        ok(
            getUseCase
                .get(GetCompanyPositionsQuery(principal.accountId, companyId))
                .map { it.toResponse() },
        )

    @PostMapping(consumes = [MediaType.APPLICATION_JSON_VALUE], produces = [MediaType.APPLICATION_JSON_VALUE])
    @Operation(summary = "회사 custom 직급 생성", description = "대표자 시스템 직급을 제외한 회사별 직급을 생성한다.")
    @ApiResponse(responseCode = "201", description = "직급 생성 완료")
    @ApiResponse(responseCode = "400", description = "직급 이름 또는 회사 ID 입력값 오류")
    @ApiResponse(responseCode = "404", description = "회사를 찾을 수 없음")
    @ApiResponse(responseCode = "409", description = "CP002: 같은 이름의 활성 직급이 이미 존재함")
    fun create(
        @AuthenticationPrincipal principal: AccountPrincipal,
        @PathVariable @Positive companyId: Long,
        @Valid @RequestBody request: CreateCompanyPositionRequest,
    ): ResponseEntity<CommonResponse<CompanyPositionResponse>> =
        ResponseEntity
            .status(HttpStatus.CREATED)
            .cacheControl(CacheControl.noStore())
            .body(
                CommonResponse.success(
                    createUseCase
                        .create(CreateCompanyPositionCommand(principal.accountId, companyId, request.name))
                        .toResponse(),
                ),
            )

    @PatchMapping(
        "/{positionId}",
        consumes = [MediaType.APPLICATION_JSON_VALUE],
        produces = [MediaType.APPLICATION_JSON_VALUE],
    )
    @Operation(summary = "회사 custom 직급 이름 변경", description = "expectedVersion과 일치하는 활성 custom 직급의 이름을 변경한다.")
    @ApiResponse(responseCode = "200", description = "직급 이름 변경 완료")
    @ApiResponse(responseCode = "400", description = "직급 이름, ID 또는 expectedVersion 입력값 오류")
    @ApiResponse(responseCode = "404", description = "CP001: 회사에 속한 활성 직급을 찾을 수 없음")
    @ApiResponse(
        responseCode = "409",
        description = "CP002: 활성 이름 중복, CP003: 대표자 시스템 직급, CP005: stale expectedVersion",
    )
    fun rename(
        @AuthenticationPrincipal principal: AccountPrincipal,
        @PathVariable @Positive companyId: Long,
        @PathVariable @Positive positionId: Long,
        @Valid @RequestBody request: RenameCompanyPositionRequest,
    ): ResponseEntity<CommonResponse<CompanyPositionResponse>> =
        ok(
            renameUseCase
                .rename(
                    RenameCompanyPositionCommand(
                        principal.accountId,
                        companyId,
                        positionId,
                        request.name,
                        request.expectedVersion,
                    ),
                ).toResponse(),
        )

    @DeleteMapping("/{positionId}", produces = [MediaType.APPLICATION_JSON_VALUE])
    @Operation(summary = "회사 custom 직급 삭제", description = "사용 중이지 않은 활성 custom 직급을 expectedVersion으로 삭제한다.")
    @ApiResponse(responseCode = "200", description = "직급 삭제 완료")
    @ApiResponse(responseCode = "400", description = "ID 또는 expectedVersion 입력값 오류")
    @ApiResponse(responseCode = "404", description = "CP001: 회사에 속한 활성 직급을 찾을 수 없음")
    @ApiResponse(
        responseCode = "409",
        description = "CP003: 대표자 시스템 직급, CP004: 활성 구성원이 사용 중, CP005: stale expectedVersion",
    )
    fun delete(
        @AuthenticationPrincipal principal: AccountPrincipal,
        @PathVariable @Positive companyId: Long,
        @PathVariable @Positive positionId: Long,
        @RequestParam @Positive expectedVersion: Long,
    ): ResponseEntity<CommonResponse<DeletedCompanyPositionResponse>> =
        ok(
            deleteUseCase
                .delete(
                    DeleteCompanyPositionCommand(
                        principal.accountId,
                        companyId,
                        positionId,
                        expectedVersion,
                    ),
                ).toResponse(),
        )

    private fun <T> ok(body: T): ResponseEntity<CommonResponse<T>> =
        ResponseEntity
            .ok()
            .cacheControl(CacheControl.noStore())
            .body(CommonResponse.success(body))
}

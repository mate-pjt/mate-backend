package kr.co.mate.mate_api.adapter.input.web.companydocument

import jakarta.validation.constraints.Max
import jakarta.validation.constraints.Min
import jakarta.validation.constraints.Positive
import kr.co.mate.mate_api.adapter.input.web.companydocument.response.CompanyDocumentBoxPageResponse
import kr.co.mate.mate_api.adapter.input.web.companydocument.response.toResponse
import kr.co.mate.mate_api.application.port.input.auth.AccountPrincipal
import kr.co.mate.mate_api.application.port.input.companydocument.CompanyDocumentBoxPageQuery
import kr.co.mate.mate_api.application.port.input.companydocument.CompanyDocumentBoxQueryUseCase
import kr.co.mate.mate_api.global.common.CommonResponse
import org.springframework.http.CacheControl
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.validation.annotation.Validated
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController

/** 마이페이지 회사 서류함의 page 조회를 별도 회사 자원 경로로 제공한다. */
@Validated
@RestController
class CompanyDocumentBoxController(
    private val queryUseCase: CompanyDocumentBoxQueryUseCase,
) {
    /** 로그인 계정이 관리할 수 있는 회사 문서를 page JSON으로 반환한다. */
    @GetMapping("/api/v1/companies/{companyId}/documents", produces = [MediaType.APPLICATION_JSON_VALUE])
    fun findPage(
        @AuthenticationPrincipal principal: AccountPrincipal,
        @PathVariable @Positive companyId: Long,
        @RequestParam(defaultValue = "0") @Min(0) page: Int,
        @RequestParam(defaultValue = "20") @Min(1) @Max(100) size: Int,
    ): ResponseEntity<CommonResponse<CompanyDocumentBoxPageResponse>> {
        val result =
            queryUseCase.findPage(
                CompanyDocumentBoxPageQuery(
                    actorAccountId = principal.accountId,
                    companyId = companyId,
                    page = page,
                    size = size,
                ),
            )
        return ResponseEntity
            .ok()
            .cacheControl(CacheControl.noStore())
            .body(CommonResponse.success(result.toResponse()))
    }
}

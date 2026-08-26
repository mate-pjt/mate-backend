package kr.co.mate.mate_api.adapter.input.web.companysearch

import jakarta.validation.constraints.Max
import jakarta.validation.constraints.Min
import kr.co.mate.mate_api.adapter.input.web.companysearch.response.CompanySearchPageResponse
import kr.co.mate.mate_api.adapter.input.web.companysearch.response.toResponse
import kr.co.mate.mate_api.application.port.input.auth.AccountPrincipal
import kr.co.mate.mate_api.application.port.input.companysearch.CompanySearchQuery
import kr.co.mate.mate_api.application.port.input.companysearch.CompanySearchUseCase
import kr.co.mate.mate_api.global.common.CommonResponse
import org.springframework.http.CacheControl
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.validation.annotation.Validated
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController

/** 가입 사용자의 회사 검색 요청을 공개 필드만 포함하는 page 응답으로 변환한다. */
@Validated
@RestController
@RequestMapping("/api/v1/companies/search")
class CompanySearchController(
    private val useCase: CompanySearchUseCase,
) {
    @GetMapping(produces = [MediaType.APPLICATION_JSON_VALUE])
    fun search(
        @Suppress("UNUSED_PARAMETER") @AuthenticationPrincipal principal: AccountPrincipal,
        @RequestParam query: String,
        @RequestParam(defaultValue = "0") @Min(0) page: Int,
        @RequestParam(defaultValue = "20") @Min(1) @Max(50) size: Int,
    ): ResponseEntity<CommonResponse<CompanySearchPageResponse>> =
        ResponseEntity
            .ok()
            .cacheControl(CacheControl.noStore())
            .body(CommonResponse.success(useCase.search(CompanySearchQuery(query, page, size)).toResponse()))
}

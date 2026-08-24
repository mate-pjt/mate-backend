package kr.co.mate.mate_api.adapter.input.web.companymembership

import kr.co.mate.mate_api.adapter.input.web.companymembership.response.CompanyPermissionDefinitionResponse
import kr.co.mate.mate_api.adapter.input.web.companymembership.response.toResponse
import kr.co.mate.mate_api.application.port.input.auth.AccountPrincipal
import kr.co.mate.mate_api.application.port.input.companymembership.GetCompanyPermissionDefinitionsUseCase
import kr.co.mate.mate_api.global.common.CommonResponse
import org.springframework.http.CacheControl
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController

/** 인증 Account가 권한 선택 UI에 사용할 bounded registry를 조회한다. */
@RestController
@RequestMapping("/api/v1/company-permission-definitions")
class CompanyPermissionDefinitionController(
    private val getUseCase: GetCompanyPermissionDefinitionsUseCase,
) {
    @Suppress("UNUSED_PARAMETER")
    @GetMapping(produces = [MediaType.APPLICATION_JSON_VALUE])
    fun get(
        @AuthenticationPrincipal principal: AccountPrincipal,
    ): ResponseEntity<CommonResponse<CompanyPermissionDefinitionResponse>> =
        ResponseEntity
            .ok()
            .cacheControl(CacheControl.noStore())
            .body(CommonResponse.success(getUseCase.get().toResponse()))
}

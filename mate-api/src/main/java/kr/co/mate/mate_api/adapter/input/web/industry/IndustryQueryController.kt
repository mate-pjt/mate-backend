package kr.co.mate.mate_api.adapter.input.web.industry

import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.tags.Tag
import jakarta.validation.Valid
import kr.co.mate.mate_api.adapter.input.web.industry.request.IndustrySearchRequest
import kr.co.mate.mate_api.adapter.input.web.industry.request.toQuery
import kr.co.mate.mate_api.adapter.input.web.industry.response.IndustryCategoryListResponse
import kr.co.mate.mate_api.adapter.input.web.industry.response.IndustrySearchResponse
import kr.co.mate.mate_api.adapter.input.web.industry.response.toResponse
import kr.co.mate.mate_api.application.port.input.industry.IndustryMasterUseCase
import kr.co.mate.mate_api.global.common.CommonResponse
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.ModelAttribute
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController

/**
 * 사용자 화면에서 사용하는 업종 필터 조회 HTTP endpoint를 제공한다.
 *
 * 화면의 `전체` 대분류는 DB category가 아니므로, 전체 선택 시에는 categoryCode 없이 업종 목록을 조회한다.
 */
@Tag(name = "업종 필터 조회 API", description = "사용자 화면에서 업종 대분류와 업종 옵션을 조회하는 API")
@RestController
@RequestMapping("/api/v1/industries")
class IndustryQueryController(
    private val useCase: IndustryMasterUseCase,
) {
    /**
     * 업종 필터 왼쪽 영역에 보여줄 Mate 대분류 목록을 조회한다.
     */
    @Operation(
        summary = "업종 대분류 목록 조회",
        description = "사용자 업종 필터에서 사용할 Mate 대분류 목록과 대분류별 active 업종 수를 조회한다.",
    )
    @GetMapping("/categories", produces = [MediaType.APPLICATION_JSON_VALUE])
    fun getIndustryCategories(): ResponseEntity<CommonResponse<IndustryCategoryListResponse>> {
        val result = useCase.getFilterCategories()

        return ResponseEntity.ok(CommonResponse.success(result.toResponse()))
    }

    /**
     * 업종 필터 오른쪽 영역에 보여줄 업종 목록을 조회한다.
     */
    @Operation(
        summary = "업종 목록/검색 조회",
        description = "categoryCode가 없으면 전체 active 업종을, 있으면 해당 대분류의 active 업종을 가나다순으로 조회한다.",
    )
    @GetMapping(produces = [MediaType.APPLICATION_JSON_VALUE])
    fun getIndustries(
        @Valid @ModelAttribute request: IndustrySearchRequest,
    ): ResponseEntity<CommonResponse<IndustrySearchResponse>> {
        val result = useCase.searchIndustries(request.toQuery())

        return ResponseEntity.ok(CommonResponse.success(result.toResponse()))
    }
}

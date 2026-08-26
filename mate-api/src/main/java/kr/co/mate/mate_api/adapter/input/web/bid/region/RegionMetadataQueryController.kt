package kr.co.mate.mate_api.adapter.input.web.bid.region

import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.media.Schema
import io.swagger.v3.oas.annotations.tags.Tag
import kr.co.mate.mate_api.application.port.input.bid.region.RegionMetadataListResult
import kr.co.mate.mate_api.application.port.input.bid.region.RegionMetadataQueryUseCase
import kr.co.mate.mate_api.global.common.CommonResponse
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController

/** 사용자 공고 필터에 표시할 현재 지역 선택지를 제공한다. */
@Tag(name = "지역 필터 조회 API", description = "사용자 공고 필터에서 선택할 현재 행정구역을 조회한다.")
@RestController
@RequestMapping("/api/v1/regions")
class RegionMetadataQueryController(
    private val useCase: RegionMetadataQueryUseCase,
) {
    /** 현재 선택 가능한 지역과 상위 지역 관계를 공개 응답으로 반환한다. */
    @Operation(summary = "지역 목록 조회", description = "현재 시·도와 시·군·구를 상위 지역 code와 함께 조회한다.")
    @GetMapping(produces = [MediaType.APPLICATION_JSON_VALUE])
    fun getRegions(): ResponseEntity<CommonResponse<RegionMetadataListResponse>> =
        ResponseEntity.ok(CommonResponse.success(useCase.getRegions().toResponse()))
}

/** 지역 필터 선택지 전체를 담는 API 응답이다. */
@Schema(description = "지역 필터 선택지")
data class RegionMetadataListResponse(
    val items: List<RegionMetadataResponse>,
)

/** 지역 코드와 화면 표시 이름, 상위 지역 관계를 담는 API 응답 항목이다. */
data class RegionMetadataResponse(
    val code: String,
    val name: String,
    val fullName: String,
    val parentCode: String?,
    val depth: Int,
)

private fun RegionMetadataListResult.toResponse(): RegionMetadataListResponse =
    RegionMetadataListResponse(
        items = items.map { RegionMetadataResponse(it.code, it.name, it.fullName, it.parentCode, it.depth) },
    )

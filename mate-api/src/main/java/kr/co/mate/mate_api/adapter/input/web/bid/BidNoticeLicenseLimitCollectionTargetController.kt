package kr.co.mate.mate_api.adapter.input.web.bid

import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.tags.Tag
import jakarta.validation.Valid
import kr.co.mate.mate_api.adapter.input.web.bid.request.BidNoticeLicenseLimitCollectionTargetRequest
import kr.co.mate.mate_api.adapter.input.web.bid.request.toQuery
import kr.co.mate.mate_api.adapter.input.web.bid.response.BidNoticeLicenseLimitCollectionTargetResponse
import kr.co.mate.mate_api.adapter.input.web.bid.response.toResponse
import kr.co.mate.mate_api.application.port.input.bid.licenselimit.BidNoticeLicenseLimitCollectionTargetUseCase
import kr.co.mate.mate_api.global.common.CommonResponse
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.ModelAttribute
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController

/**
 * Airflow가 나라장터 면허제한 API를 호출할 공고 목록을 조회할 때 사용하는 internal controller다.
 */
@Tag(name = "공고 면허제한 수집 대상 내부 API", description = "Airflow가 호출할 면허제한 수집 대상 공고 목록 조회 API")
@RestController
@RequestMapping("/internal/v1/nara/bid-notices/license-limit-collection-targets")
class BidNoticeLicenseLimitCollectionTargetController(
    private val useCase: BidNoticeLicenseLimitCollectionTargetUseCase,
) {
    /**
     * 저장된 공고 중 아직 면허제한 수집이 필요한 공고 목록을 반환한다.
     */
    @Operation(
        summary = "공고 면허제한 수집 대상 조회",
        description =
            """
            Airflow가 나라장터 getBidPblancListInfoLicenseLimit API를 호출할 대상 공고를 조회한다.
            기본값은 RECENT/공사/마감 전/limit 100이며, 응답의 bidNtceNo와 bidNtceOrd로 나라장터 API를 호출한다.
            """,
    )
    @GetMapping(produces = [MediaType.APPLICATION_JSON_VALUE])
    fun getTargets(
        @Valid @ModelAttribute request: BidNoticeLicenseLimitCollectionTargetRequest,
    ): ResponseEntity<CommonResponse<BidNoticeLicenseLimitCollectionTargetResponse>> {
        val result = useCase.getTargets(request.toQuery())

        return ResponseEntity.ok(CommonResponse.success(result.toResponse()))
    }
}

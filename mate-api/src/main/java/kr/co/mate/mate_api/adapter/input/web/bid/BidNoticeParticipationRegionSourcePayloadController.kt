package kr.co.mate.mate_api.adapter.input.web.bid

import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.tags.Tag
import jakarta.validation.Valid
import kr.co.mate.mate_api.adapter.input.web.bid.request.BidNoticeParticipationRegionSourcePayloadIngestRequest
import kr.co.mate.mate_api.adapter.input.web.bid.request.toCommand
import kr.co.mate.mate_api.adapter.input.web.bid.response.BidNoticeParticipationRegionSourcePayloadIngestResponse
import kr.co.mate.mate_api.adapter.input.web.bid.response.toResponse
import kr.co.mate.mate_api.application.port.input.bid.participationregion.BidNoticeParticipationRegionSourcePayloadIngestionUseCase
import kr.co.mate.mate_api.global.common.CommonResponse
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController

/**
 * Airflow가 수집한 나라장터 참가가능지역 원문 JSON을 backend에 전달할 때 사용하는 internal controller다.
 */
@Tag(name = "공고 참가가능지역 원문 수집 내부 API", description = "Airflow가 호출하는 공고 참가가능지역 원문 JSON 저장 API")
@RestController
@RequestMapping("/internal/v1/nara/bid-notice-participation-regions/source-payloads")
class BidNoticeParticipationRegionSourcePayloadController(
    private val useCase: BidNoticeParticipationRegionSourcePayloadIngestionUseCase,
) {
    /**
     * 나라장터 참가가능지역 원문 JSON을 멱등하게 저장하고 비동기 정규화를 요청한다.
     */
    @Operation(
        summary = "공고 참가가능지역 원문 JSON 저장",
        description =
            """
            Airflow가 수집한 나라장터 입찰공고정보서비스 참가가능지역 원문 JSON을 requestKey 기준으로 멱등 저장한다.
            신규 저장 데이터는 transaction commit 이후 내부 이벤트를 통해 비동기로 정규화한다.
            source는 NARA, operation은 getBidPblancListInfoPrtcptPsblRgn만 허용한다.
            """,
    )
    @PostMapping(
        consumes = [MediaType.APPLICATION_JSON_VALUE],
        produces = [MediaType.APPLICATION_JSON_VALUE],
    )
    fun ingest(
        @Valid @RequestBody request: BidNoticeParticipationRegionSourcePayloadIngestRequest,
    ): ResponseEntity<CommonResponse<BidNoticeParticipationRegionSourcePayloadIngestResponse>> {
        val result = useCase.ingest(request.toCommand())

        return ResponseEntity.ok(CommonResponse.success(result.toResponse()))
    }
}

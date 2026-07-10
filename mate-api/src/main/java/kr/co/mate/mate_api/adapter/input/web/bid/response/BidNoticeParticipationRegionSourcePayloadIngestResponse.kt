package kr.co.mate.mate_api.adapter.input.web.bid.response

import io.swagger.v3.oas.annotations.media.Schema
import kr.co.mate.mate_api.application.port.input.bid.participationregion.BidNoticeParticipationRegionSourcePayloadIngestResult
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeParticipationRegionSourcePayloadStatus

/**
 * 참가가능지역 원문 JSON의 저장 접수 결과를 Airflow에 돌려주는 response DTO다.
 */
@Schema(description = "공고 참가가능지역 원문 JSON 저장 접수 결과")
data class BidNoticeParticipationRegionSourcePayloadIngestResponse(
    @field:Schema(description = "저장된 참가가능지역 원문 JSON ID", example = "31")
    val sourcePayloadId: Long,
    @field:Schema(
        description = "요청에서 전달한 멱등 키",
        example = "nara-participation-region:getBidPblancListInfoPrtcptPsblRgn:run=101:page=1",
    )
    val requestKey: String,
    @field:Schema(description = "원문 JSON 처리 상태. 신규 저장 직후에는 RECEIVED다.", example = "RECEIVED")
    val status: BidNoticeParticipationRegionSourcePayloadStatus,
    @field:Schema(description = "원문에서 확인한 참가가능지역 item 수", example = "100")
    val receivedItemCount: Int,
    @field:Schema(description = "공고별 참가가능지역 저장에 성공한 item 수", example = "0")
    val succeededItemCount: Int,
    @field:Schema(description = "파싱 또는 매칭 처리에 실패한 item 수", example = "0")
    val failedItemCount: Int,
    @field:Schema(description = "같은 requestKey가 이미 저장되어 있었는지 여부", example = "false")
    val duplicate: Boolean,
)

/**
 * Application 처리 결과를 internal API 응답으로 변환한다.
 */
fun BidNoticeParticipationRegionSourcePayloadIngestResult.toResponse(): BidNoticeParticipationRegionSourcePayloadIngestResponse =
    BidNoticeParticipationRegionSourcePayloadIngestResponse(
        sourcePayloadId = sourcePayloadId,
        requestKey = requestKey,
        status = status,
        receivedItemCount = receivedItemCount,
        succeededItemCount = succeededItemCount,
        failedItemCount = failedItemCount,
        duplicate = duplicate,
    )

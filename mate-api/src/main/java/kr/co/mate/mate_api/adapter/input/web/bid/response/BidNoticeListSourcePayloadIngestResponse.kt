package kr.co.mate.mate_api.adapter.input.web.bid.response

import io.swagger.v3.oas.annotations.media.Schema
import kr.co.mate.mate_api.application.port.input.bid.bidnoticelist.BidNoticeListSourcePayloadIngestResult
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraSourcePayloadJobStatus

@Schema(description = "나라장터 원본 payload 저장 결과")
data class BidNoticeListSourcePayloadIngestResponse(
    @field:Schema(description = "저장된 source payload ID", example = "101")
    val id: Long,
    @field:Schema(
        description = "요청에서 전달한 멱등 키",
        example = "NARA:GET_BID_PBLANC_LIST_INFO_CNSTWK:div=1:from=202606131000:to=202606131029:page=1:rows=100",
    )
    val requestKey: String,
    @field:Schema(description = "source payload 처리 상태", example = "RECEIVED")
    val status: NaraSourcePayloadJobStatus,
    @field:Schema(description = "같은 requestKey가 이미 저장되어 있었는지 여부", example = "false")
    val duplicate: Boolean,
)

fun BidNoticeListSourcePayloadIngestResult.toResponse(): BidNoticeListSourcePayloadIngestResponse =
    BidNoticeListSourcePayloadIngestResponse(
        id = id,
        requestKey = requestKey,
        status = status,
        duplicate = duplicate,
    )

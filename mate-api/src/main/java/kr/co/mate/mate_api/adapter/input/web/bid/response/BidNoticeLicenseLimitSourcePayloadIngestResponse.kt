package kr.co.mate.mate_api.adapter.input.web.bid.response

import io.swagger.v3.oas.annotations.media.Schema
import kr.co.mate.mate_api.application.port.input.bid.licenselimit.BidNoticeLicenseLimitSourcePayloadIngestResult
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraSourcePayloadJobStatus

/**
 * 공고 면허제한 원문 ingest 처리 결과를 Airflow에 돌려주는 response DTO다.
 */
@Schema(description = "공고 면허제한 원문 ingest 처리 결과")
data class BidNoticeLicenseLimitSourcePayloadIngestResponse(
    @field:Schema(description = "저장된 면허제한 원문 snapshot ID", example = "21")
    val sourcePayloadId: Long,
    @field:Schema(
        description = "요청에서 전달한 멱등 키",
        example = "nara-bid-license-limit:getBidPblancListInfoLicenseLimit:2026-07-05:page=1:rows=100",
    )
    val requestKey: String,
    @field:Schema(
        description =
            "공통 Job 상태를 기반으로 만든 접수 응답 상태. " +
                "신규 접수와 처리 중(PROCESSING, RETRY_WAIT)인 중복 요청은 RECEIVED로 표현하고, " +
                "완료된 중복 요청은 PROCESSED, PARTIALLY_PROCESSED, FAILED를 그대로 반환한다.",
        example = "RECEIVED",
    )
    val status: NaraSourcePayloadJobStatus,
    @field:Schema(description = "응답 시점 공통 Job에 기록된 전체 item 수", example = "100")
    val receivedItemCount: Int,
    @field:Schema(description = "응답 시점 공통 Job에 기록된 정규화 성공 item 수", example = "98")
    val succeededItemCount: Int,
    @field:Schema(description = "응답 시점 공통 Job에 기록된 실패 item 수", example = "2")
    val failedItemCount: Int,
    @field:Schema(description = "같은 requestKey가 이미 저장되어 있었는지 여부", example = "false")
    val duplicate: Boolean,
)

fun BidNoticeLicenseLimitSourcePayloadIngestResult.toResponse(): BidNoticeLicenseLimitSourcePayloadIngestResponse =
    BidNoticeLicenseLimitSourcePayloadIngestResponse(
        sourcePayloadId = sourcePayloadId,
        requestKey = requestKey,
        status = status,
        receivedItemCount = receivedItemCount,
        succeededItemCount = succeededItemCount,
        failedItemCount = failedItemCount,
        duplicate = duplicate,
    )

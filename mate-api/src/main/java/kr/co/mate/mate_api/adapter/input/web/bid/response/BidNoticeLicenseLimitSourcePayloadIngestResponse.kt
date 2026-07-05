package kr.co.mate.mate_api.adapter.input.web.bid.response

import io.swagger.v3.oas.annotations.media.Schema
import kr.co.mate.mate_api.application.port.input.bid.licenselimit.BidNoticeLicenseLimitSourcePayloadIngestResult
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeLicenseLimitSourcePayloadStatus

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
    @field:Schema(description = "면허제한 원문 snapshot 처리 상태", example = "PROCESSED")
    val status: BidNoticeLicenseLimitSourcePayloadStatus,
    @field:Schema(description = "원문에서 확인한 면허제한 item 수", example = "100")
    val receivedItemCount: Int,
    @field:Schema(description = "정규화 저장에 성공한 item 수", example = "98")
    val succeededItemCount: Int,
    @field:Schema(description = "파싱 실패나 공고 미매칭으로 실패 기록에 남긴 item 수", example = "2")
    val failedItemCount: Int,
    @field:Schema(description = "저장된 제한그룹 수", example = "80")
    val normalizedGroupCount: Int,
    @field:Schema(description = "저장된 제한요건 수", example = "98")
    val normalizedRequirementCount: Int,
    @field:Schema(description = "저장된 허용업종 후보 수", example = "140")
    val normalizedAllowedIndustryCount: Int,
    @field:Schema(description = "검색용 공고-업종 인덱스에 연결된 업종 수", example = "120")
    val indexedIndustryCount: Int,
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
        normalizedGroupCount = normalizedGroupCount,
        normalizedRequirementCount = normalizedRequirementCount,
        normalizedAllowedIndustryCount = normalizedAllowedIndustryCount,
        indexedIndustryCount = indexedIndustryCount,
        duplicate = duplicate,
    )

package kr.co.mate.mate_api.adapter.input.web.industry.response

import io.swagger.v3.oas.annotations.media.Schema

/**
 * 업종 마스터 bulk 저장 결과를 Airflow에 돌려주는 response DTO다.
 *
 * Airflow는 이 숫자를 로그로 남겨 수집 batch가 신규 저장, 갱신, skip 중 어디에 해당했는지 확인할 수 있다.
 */
@Schema(description = "업종 마스터 bulk 저장 결과")
data class IndustryMasterBulkUpsertResponse(
    @field:Schema(description = "요청에서 전달한 batch 추적 키", example = "nara-industry-master:2026-07-02:001")
    val requestKey: String,
    @field:Schema(description = "HTTP request로 전달받은 업종 item 수", example = "100")
    val receivedCount: Int,
    @field:Schema(description = "새로 저장된 업종 수", example = "10")
    val insertedCount: Int,
    @field:Schema(description = "기존 row가 갱신된 업종 수", example = "90")
    val updatedCount: Int,
    @field:Schema(description = "Mate soft delete 정책 때문에 저장하지 않은 업종 수", example = "0")
    val skippedCount: Int,
)

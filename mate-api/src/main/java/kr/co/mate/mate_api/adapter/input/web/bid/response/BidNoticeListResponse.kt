package kr.co.mate.mate_api.adapter.input.web.bid.response

import io.swagger.v3.oas.annotations.media.Schema

/**
 * 공고 목록 조회 API의 최상위 data payload다.
 *
 * 목록 item과 pagination metadata를 함께 내려준다.
 */
@Schema(description = "입찰공고 목록 조회 결과")
data class BidNoticeListResponse(
    @field:Schema(description = "공고 목록")
    val items: List<BidNoticeSummaryResponse>,
    @field:Schema(description = "0부터 시작하는 현재 page", example = "0")
    val page: Int,
    @field:Schema(description = "page 크기", example = "20")
    val size: Int,
    @field:Schema(description = "조건에 맞는 전체 공고 수", example = "132")
    val totalElements: Long,
    @field:Schema(description = "전체 page 수", example = "7")
    val totalPages: Int,
    @field:Schema(description = "다음 page 존재 여부", example = "true")
    val hasNext: Boolean,
)

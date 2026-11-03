package kr.co.mate.mate_api.adapter.input.web.bid.request

import io.swagger.v3.oas.annotations.media.Schema
import jakarta.validation.constraints.Max
import jakarta.validation.constraints.Min
import jakarta.validation.constraints.Pattern
import kr.co.mate.mate_api.application.port.input.bid.relatednotice.RelatedBidNoticeQuery
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException

/** `GET /api/v1/bid-notices/{bidNoticeId}/related-notices`의 query parameter 묶음이다. */
@Schema(description = "같은 업종·품목 최근공고 조회 조건")
data class RelatedBidNoticeRequest(
    @field:Pattern(regexp = BID_CLSFC_NO_PATTERN)
    @field:Schema(
        description = "다중 분류 공고에서 선택한 canonical 분류번호",
        example = "1",
        nullable = true,
        pattern = BID_CLSFC_NO_PATTERN,
    )
    val bidClsfcNo: String? = null,
    @field:Min(0)
    @field:Schema(description = "0부터 시작하는 page 번호", example = "0", defaultValue = "0", minimum = "0")
    val page: Int = RelatedBidNoticeQuery.DEFAULT_PAGE,
    @field:Min(1)
    @field:Max(100)
    @field:Schema(
        description = "page 크기. 최대 100",
        example = "20",
        defaultValue = "20",
        minimum = "1",
        maximum = "100",
    )
    val size: Int = RelatedBidNoticeQuery.DEFAULT_SIZE,
)

/** HTTP 입력 범위와 offset overflow를 검증해 application query로 바꾼다. */
fun RelatedBidNoticeRequest.toQuery(bidNoticeId: Long): RelatedBidNoticeQuery {
    if (
        bidNoticeId <= 0L ||
        page < 0 ||
        size !in 1..RelatedBidNoticeQuery.MAX_SIZE ||
        page.toLong() * size.toLong() > Int.MAX_VALUE
    ) {
        throw MateException(GlobalErrorCode.INVALID_INPUT_VALUE, "관련 공고 조회 page, size 또는 공고 ID가 올바르지 않습니다.")
    }
    return RelatedBidNoticeQuery(
        bidNoticeId = bidNoticeId,
        bidClsfcNo = bidClsfcNo,
        page = page,
        size = size,
    )
}

private const val BID_CLSFC_NO_PATTERN = "^(0|[1-9][0-9]{0,49})$"

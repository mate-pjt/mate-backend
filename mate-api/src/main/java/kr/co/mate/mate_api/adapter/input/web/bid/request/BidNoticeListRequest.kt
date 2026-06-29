package kr.co.mate.mate_api.adapter.input.web.bid.request

import io.swagger.v3.oas.annotations.media.Schema
import jakarta.validation.constraints.Max
import jakarta.validation.constraints.Min
import kr.co.mate.mate_api.application.port.input.bid.notice.query.BidNoticeListQuery
import kr.co.mate.mate_api.application.port.input.bid.notice.query.BidNoticeListSort
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.springframework.format.annotation.DateTimeFormat
import java.time.LocalDate

/**
 * `GET /api/v1/bid-notices`의 query parameter 묶음이다.
 *
 * 단일 필드 범위는 Bean Validation으로 먼저 걸러지고, 날짜 범위와 sort 같은 목록 조회 정책은 `toQuery()`에서 검증된다.
 */
@Schema(description = "입찰공고 목록 조회 조건")
data class BidNoticeListRequest(
    @field:Schema(description = "공고명, 공고기관, 수요기관, 공고번호 부분 검색어", example = "환경개선공사")
    val keyword: String? = null,
    @field:DateTimeFormat(iso = DateTimeFormat.ISO.DATE)
    @field:Schema(description = "투찰 마감일 시작일. KST 날짜 기준", example = "2026-07-01", type = "string", format = "date")
    val bidCloseFrom: LocalDate? = null,
    @field:DateTimeFormat(iso = DateTimeFormat.ISO.DATE)
    @field:Schema(description = "투찰 마감일 종료일. KST 날짜 기준", example = "2026-07-31", type = "string", format = "date")
    val bidCloseTo: LocalDate? = null,
    @field:Min(0)
    @field:Schema(description = "0부터 시작하는 page 번호", example = "0", defaultValue = "0", minimum = "0")
    val page: Int = BidNoticeListQuery.DEFAULT_PAGE,
    @field:Min(1)
    @field:Max(100)
    @field:Schema(description = "page 크기. 최대 100", example = "20", defaultValue = "20", minimum = "1", maximum = "100")
    val size: Int = BidNoticeListQuery.DEFAULT_SIZE,
    @field:Schema(
        description = "정렬 조건. 1차 API는 투찰 마감일 오름차순만 지원한다.",
        example = "bidCloseAt,asc",
        defaultValue = "bidCloseAt,asc",
        allowableValues = ["bidCloseAt,asc"],
    )
    val sort: String = BidNoticeListSort.BID_CLOSE_ASC.parameterValue,
)

/**
 * Web request DTO를 목록 조회 use case query로 바꾼다.
 *
 * Controller가 use case를 호출하기 직전에 사용하며, blank keyword는 검색 조건 없음으로 정규화한다.
 */
fun BidNoticeListRequest.toQuery(): BidNoticeListQuery {
    validate()

    return BidNoticeListQuery(
        keyword = keyword?.trim()?.takeIf { it.isNotEmpty() },
        bidCloseFrom = bidCloseFrom,
        bidCloseTo = bidCloseTo,
        page = page,
        size = size,
        sort = parseSort(),
    )
}

private fun BidNoticeListRequest.validate() {
    if (page < 0) {
        invalidInput("page는 0 이상이어야 합니다.")
    }
    if (size !in 1..BidNoticeListQuery.MAX_SIZE) {
        invalidInput("size는 1 이상 ${BidNoticeListQuery.MAX_SIZE} 이하여야 합니다.")
    }
    if (bidCloseFrom != null && bidCloseTo != null && bidCloseFrom.isAfter(bidCloseTo)) {
        invalidInput("bidCloseFrom은 bidCloseTo보다 늦을 수 없습니다.")
    }
    if (page.toLong() * size.toLong() > Int.MAX_VALUE) {
        invalidInput("page와 size 조합이 너무 큽니다.")
    }
}

private fun BidNoticeListRequest.parseSort(): BidNoticeListSort =
    BidNoticeListSort.entries.firstOrNull { it.parameterValue == sort }
        ?: invalidInput("지원하지 않는 sort입니다. sort=$sort")

private fun invalidInput(message: String): Nothing =
    throw MateException(
        GlobalErrorCode.INVALID_INPUT_VALUE,
        message,
    )

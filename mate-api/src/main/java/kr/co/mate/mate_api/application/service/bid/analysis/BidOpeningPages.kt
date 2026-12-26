package kr.co.mate.mate_api.application.service.bid.analysis

import kr.co.mate.mate_api.application.port.input.bid.analysis.BidOpeningPageResult
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException

private const val MAX_PAGE_SIZE = 100

internal fun requirePage(
    page: Int,
    size: Int,
) {
    if (page < 0 || size !in 1..MAX_PAGE_SIZE) {
        throw MateException(GlobalErrorCode.INVALID_INPUT_VALUE, "page는 0 이상이고 size는 1부터 ${MAX_PAGE_SIZE}까지여야 합니다.")
    }
}

/** 이미 정렬한 목록에서 한 쪽을 자른다. 마지막 쪽을 넘으면 빈 목록이다. */
internal fun <T> List<T>.toPage(
    page: Int,
    size: Int,
): BidOpeningPageResult<T> {
    val from = minOf(page.toLong() * size, this.size.toLong()).toInt()
    return BidOpeningPageResult(subList(from, minOf(from + size, this.size)), page, size, totalElements = this.size)
}

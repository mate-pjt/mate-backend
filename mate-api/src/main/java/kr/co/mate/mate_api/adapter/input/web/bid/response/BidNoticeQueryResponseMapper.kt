package kr.co.mate.mate_api.adapter.input.web.bid.response

import kr.co.mate.mate_api.application.port.input.bid.notice.result.BidNoticeListResult
import kr.co.mate.mate_api.application.port.input.bid.notice.result.BidNoticeSummaryResult
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneId

private val RESPONSE_ZONE: ZoneId = ZoneId.of("Asia/Seoul")

/**
 * 목록 조회 use case 결과를 HTTP response DTO로 바꾼다.
 *
 * `BidNoticeQueryController.getBidNotices`가 `CommonResponse.success(...)`에 담기 직전에 사용한다.
 */
fun BidNoticeListResult.toResponse(): BidNoticeListResponse =
    BidNoticeListResponse(
        items = items.map { it.toResponse() },
        page = page,
        size = size,
        totalElements = totalElements,
        totalPages = totalPages,
        hasNext = hasNext,
    )

/**
 * application summary result를 목록 item response로 바꾼다.
 *
 * application layer의 `LocalDateTime`은 API 응답에서 KST offset이 붙은 `OffsetDateTime`으로 노출한다.
 */
private fun BidNoticeSummaryResult.toResponse(): BidNoticeSummaryResponse =
    BidNoticeSummaryResponse(
        id = id,
        bidNtceNo = bidNtceNo,
        bidNtceOrd = bidNtceOrd,
        noticeName = noticeName,
        bidType = bidType,
        status = status,
        noticeAgencyName = noticeAgencyName,
        demandAgencyName = demandAgencyName,
        bidBeginAt = bidBeginAt.toResponseOffsetDateTime(),
        bidCloseAt = bidCloseAt.toResponseOffsetDateTime(),
        openAt = openAt.toResponseOffsetDateTime(),
        budgetAmount = budgetAmount?.longValue(),
        estimatedPrice = estimatedPrice?.longValue(),
        basePrice = basePrice?.longValue(),
        lowerBoundRate = lowerBoundRate,
    )

private fun LocalDateTime?.toResponseOffsetDateTime(): OffsetDateTime? = this?.atZone(RESPONSE_ZONE)?.toOffsetDateTime()

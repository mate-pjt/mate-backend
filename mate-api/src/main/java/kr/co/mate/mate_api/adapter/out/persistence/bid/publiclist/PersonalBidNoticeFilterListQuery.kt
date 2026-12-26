package kr.co.mate.mate_api.adapter.out.persistence.bid.publiclist

import kr.co.mate.mate_api.application.port.input.bid.notice.query.BidNoticeListSort
import kr.co.mate.mate_api.application.port.input.bid.notice.query.BidNoticeListView
import kr.co.mate.mate_api.application.port.out.bid.notice.PublicBidNoticeListRowPageQuery
import kr.co.mate.mate_api.application.port.out.bid.notice.query.BidNoticePageQuery
import kr.co.mate.mate_api.domain.bid.personalfilter.PersonalBidNoticeFilter
import java.time.OffsetDateTime

/**
 * 개인 필터를 전체 공고 목록의 조건으로 옮긴다. 개인 일정·금액 조건은 원래 의미로 옮긴다.
 *
 * 조건만 쓰는 조회를 위한 값이라 원문 게시일 조건은 비우고, 쪽과 정렬은 의미 없는 값을 넣는다.
 */
internal fun PersonalBidNoticeFilter.toListQuery(
    requestedAt: OffsetDateTime,
    keyword: String? = null,
) = PublicBidNoticeListRowPageQuery(
    noticeQuery =
        BidNoticePageQuery(
            keyword = keyword,
            bidTypes = bidTypes,
            statuses = emptySet(),
            progressStates = emptySet(),
            regionCodes = regionCodes,
            industryCodes = industryCodes,
            contractMethods = contractMethods,
            noticePublishedFrom = null,
            noticePublishedTo = null,
            bidCloseFrom = null,
            bidCloseTo = null,
            estimatedPriceMin = null,
            estimatedPriceMax = null,
            page = 0,
            size = 1,
            sort = BidNoticeListSort.BID_CLOSE_ASC,
            requestedAt = requestedAt,
        ),
    view = BidNoticeListView.ALL,
    dateType = dateType,
    dateFrom = dateFrom,
    dateTo = dateTo,
    amountType = amountType,
    amountMin = amountMin,
    amountMax = amountMax,
    regionOnly = regionOnly,
    jointContract = jointContract,
)

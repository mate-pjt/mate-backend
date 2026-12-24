package kr.co.mate.mate_api.application.port.out.bid.notice

import kr.co.mate.mate_api.application.port.input.bid.notice.query.BidNoticeListView
import kr.co.mate.mate_api.application.port.out.bid.notice.query.BidNoticePageQuery
import kr.co.mate.mate_api.application.port.out.bid.notice.result.BidNoticeResultSummaryReadModel
import kr.co.mate.mate_api.application.port.out.bid.notice.result.BidNoticeSummaryReadModel
import kr.co.mate.mate_api.domain.bid.personalfilter.PersonalBidNoticeAmountType
import kr.co.mate.mate_api.domain.bid.personalfilter.PersonalBidNoticeDateType
import kr.co.mate.mate_api.domain.bid.personalfilter.PersonalBidNoticeJointContract
import java.math.BigDecimal
import java.time.LocalDate

/** 전체·곧 마감 공고를 분류 행 기준 page로 읽는다. */
interface PublicBidNoticeListRowQueryPort {
    /** 같은 분류 행 집합에 조건·정렬·개수 계산·페이지 범위를 적용해 반환한다. */
    fun findPage(query: PublicBidNoticeListRowPageQuery): PublicBidNoticeListRowPageReadModel
}

/** 공고 공통 조건과 분류 행에 적용할 조건을 함께 전달한다. */
data class PublicBidNoticeListRowPageQuery(
    val noticeQuery: BidNoticePageQuery,
    val view: BidNoticeListView,
    val dateType: PersonalBidNoticeDateType?,
    val dateFrom: LocalDate?,
    val dateTo: LocalDate?,
    val amountType: PersonalBidNoticeAmountType?,
    val amountMin: Long?,
    val amountMax: Long?,
    val regionOnly: Boolean,
    val jointContract: PersonalBidNoticeJointContract,
    val successfulBidAmountMin: Long? = null,
    val successfulBidAmountMax: Long? = null,
)

/** 분류별 공개 목록의 현재 페이지 항목과 전체 행 수를 전달한다. */
data class PublicBidNoticeListRowPageReadModel(
    val items: List<PublicBidNoticeListRowReadModel>,
    val page: Int,
    val size: Int,
    val totalElements: Long,
)

/** 공개 공고 요약과 현재 표시 행의 분류 사실을 전달한다. */
data class PublicBidNoticeListRowReadModel(
    val notice: BidNoticeSummaryReadModel,
    val bidClsfcNo: String?,
    val knownClassificationCount: Int,
    val baseAmount: BigDecimal?,
    val resultSummary: BidNoticeResultSummaryReadModel? = null,
)

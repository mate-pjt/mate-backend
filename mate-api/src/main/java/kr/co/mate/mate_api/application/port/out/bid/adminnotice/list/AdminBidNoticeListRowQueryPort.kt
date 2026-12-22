package kr.co.mate.mate_api.application.port.out.bid.adminnotice.list

import kr.co.mate.mate_api.application.port.input.bid.adminnotice.list.AdminBidNoticeListQuery
import kr.co.mate.mate_api.application.port.out.bid.notice.query.BidNoticePageQuery
import kr.co.mate.mate_api.application.port.out.bid.notice.result.BidNoticeSummaryReadModel
import java.math.BigDecimal
import java.time.OffsetDateTime

/** 관리자 공고 목록을 실제 표시 행 단위로 조회하는 persistence port다. */
interface AdminBidNoticeListRowQueryPort {
    /** 공고 공통 조건을 적용한 관리자 표시 행 page를 반환한다. */
    fun findPage(query: AdminBidNoticeListRowPageQuery): AdminBidNoticeListRowPageReadModel
}

/** 공개 공고 조건을 보유하며 adminQuery는 관리자 행 전용 확장 조건의 입력이다. */
data class AdminBidNoticeListRowPageQuery(
    val noticeQuery: BidNoticePageQuery,
    val adminQuery: AdminBidNoticeListQuery,
) {
    init {
        require(noticeQuery.adminQuery == null) {
            "관리자 표시 행 query의 BidNoticePageQuery.adminQuery는 null이어야 합니다."
        }
    }
}

/** Persistence adapter가 반환하는 관리자 표시 행 page다. */
data class AdminBidNoticeListRowPageReadModel(
    val items: List<AdminBidNoticeListRowReadModel>,
    val page: Int,
    val size: Int,
    val totalElements: Long,
)

/** 공고 공통 summary와 분류 행의 원시 사실을 application service로 전달한다. */
data class AdminBidNoticeListRowReadModel(
    val notice: BidNoticeSummaryReadModel,
    val bidClsfcNo: String?,
    val observedAt: OffsetDateTime?,
    val knownClassificationCount: Int,
    val baseAmount: BigDecimal?,
)

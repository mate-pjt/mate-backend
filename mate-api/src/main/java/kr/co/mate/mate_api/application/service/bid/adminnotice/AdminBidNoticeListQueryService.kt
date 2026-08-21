package kr.co.mate.mate_api.application.service.bid.adminnotice

import kr.co.mate.mate_api.application.port.input.bid.adminnotice.list.AdminBidNoticeListItemResult
import kr.co.mate.mate_api.application.port.input.bid.adminnotice.list.AdminBidNoticeListQuery
import kr.co.mate.mate_api.application.port.input.bid.adminnotice.list.AdminBidNoticeListQueryUseCase
import kr.co.mate.mate_api.application.port.input.bid.adminnotice.list.AdminBidNoticeListResult
import kr.co.mate.mate_api.application.port.out.bid.adminnotice.AdminBidNoticeFactsPort
import kr.co.mate.mate_api.application.port.out.bid.adminnotice.baseamount.AdminBidNoticeBaseAmountSummaryPort
import kr.co.mate.mate_api.application.port.out.bid.adminnotice.list.AdminBidNoticeListRowPageQuery
import kr.co.mate.mate_api.application.port.out.bid.adminnotice.list.AdminBidNoticeListRowQueryPort
import kr.co.mate.mate_api.application.service.bid.toPageQuery
import kr.co.mate.mate_api.application.service.bid.toSummaryResult
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.OffsetDateTime

/** 표시 행 page에 공고별 facts와 기초금액 summary를 batch로 결합하는 관리자 목록 조회 service다. */
@Service
@Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
class AdminBidNoticeListQueryService(
    private val rowQueryPort: AdminBidNoticeListRowQueryPort,
    private val factsPort: AdminBidNoticeFactsPort,
    private val baseAmountSummaryPort: AdminBidNoticeBaseAmountSummaryPort,
    private val baseAmountSummaryProjector: AdminBidNoticeBaseAmountSummaryProjector,
    private val managementProjector: AdminBidNoticeListManagementProjector,
    private val rowProjector: AdminBidNoticeListRowProjector,
    private val clock: Clock,
) : AdminBidNoticeListQueryUseCase {
    /** Page의 distinct 공고 결과를 한 번씩 투영해 같은 공고의 sibling 행에 재사용한다. */
    override fun getBidNotices(query: AdminBidNoticeListQuery): AdminBidNoticeListResult {
        val rowPage =
            rowQueryPort
                .findPage(
                    AdminBidNoticeListRowPageQuery(
                        noticeQuery = query.publicQuery.toPageQuery(OffsetDateTime.now(clock)),
                        adminQuery = query,
                    ),
                )
        if (rowPage.items.isEmpty()) {
            return AdminBidNoticeListResult(emptyList(), rowPage.page, rowPage.size, rowPage.totalElements)
        }

        val bidNoticeIds = rowPage.items.map { it.notice.id }.toSet()
        val factsById = factsPort.findByBidNoticeIds(bidNoticeIds)
        val baseAmountSummaryFactsById = baseAmountSummaryPort.findByBidNoticeIds(bidNoticeIds)
        val baseAmountSummaryById =
            bidNoticeIds.associateWith { bidNoticeId ->
                val facts = factsById[bidNoticeId] ?: consistencyError("관리자 표시 행의 active 공고 facts가 없습니다. bidNoticeId=$bidNoticeId")
                val summaryFacts =
                    baseAmountSummaryFactsById[bidNoticeId]
                        ?: consistencyError("관리자 표시 행의 기초금액 summary가 없습니다. bidNoticeId=$bidNoticeId")
                if (summaryFacts.bidType != facts.bidType) {
                    consistencyError("관리자 표시 행의 facts와 기초금액 summary 공고 유형이 일치하지 않습니다. bidNoticeId=$bidNoticeId")
                }
                baseAmountSummaryProjector.project(summaryFacts)
            }
        val managementById =
            bidNoticeIds.associateWith { bidNoticeId ->
                managementProjector.project(factsById.getValue(bidNoticeId), baseAmountSummaryById.getValue(bidNoticeId))
            }
        val items =
            rowPage.items.map { row ->
                val bidNoticeId = row.notice.id
                val facts = factsById.getValue(bidNoticeId)
                if (row.notice.bidType != facts.bidType) {
                    consistencyError("관리자 표시 행과 공고 facts의 유형이 일치하지 않습니다. bidNoticeId=$bidNoticeId")
                }
                AdminBidNoticeListItemResult(
                    notice = row.notice.toSummaryResult(),
                    row = rowProjector.project(row, facts.bidType, baseAmountSummaryById.getValue(bidNoticeId)),
                    admin = managementById.getValue(bidNoticeId),
                )
            }
        return AdminBidNoticeListResult(items, rowPage.page, rowPage.size, rowPage.totalElements)
    }

    private fun consistencyError(message: String): Nothing = throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, message)
}

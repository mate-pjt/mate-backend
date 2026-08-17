package kr.co.mate.mate_api.application.service.bid

import kr.co.mate.mate_api.application.port.input.bid.notice.BidNoticeQueryUseCase
import kr.co.mate.mate_api.application.port.input.bid.notice.query.BidNoticeDetailQuery
import kr.co.mate.mate_api.application.port.input.bid.notice.query.BidNoticeListQuery
import kr.co.mate.mate_api.application.port.input.bid.notice.result.BidNoticeDetailResult
import kr.co.mate.mate_api.application.port.input.bid.notice.result.BidNoticeListResult
import kr.co.mate.mate_api.application.port.out.bid.notice.BidNoticeDisplayFactsPort
import kr.co.mate.mate_api.application.port.out.bid.notice.BidNoticeQueryPort
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.OffsetDateTime

/**
 * 공고 목록/상세 조회 use case를 구현한다.
 *
 * Persistence port에서 가져온 read model을 application result로 변환하고,
 * 상세 조회 대상이 없으면 404 예외로 바꾼다.
 */
@Service
@Transactional(readOnly = true)
class BidNoticeQueryService(
    private val bidNoticeQueryPort: BidNoticeQueryPort,
    private val bidNoticeDisplayFactsPort: BidNoticeDisplayFactsPort,
    private val clock: Clock,
) : BidNoticeQueryUseCase {
    override fun getBidNotices(query: BidNoticeListQuery): BidNoticeListResult =
        bidNoticeQueryPort
            .findPage(query.toPageQuery(OffsetDateTime.now(clock)))
            .toListResult()

    override fun getBidNotice(query: BidNoticeDetailQuery): BidNoticeDetailResult {
        val readModel =
            bidNoticeQueryPort.findDetail(query.toDetailPortQuery())
                ?: throw MateException(
                    GlobalErrorCode.RESOURCE_NOT_FOUND,
                    "입찰공고를 찾을 수 없습니다. id=${query.id}",
                )
        val facts =
            bidNoticeDisplayFactsPort.findDisplayFactsByBidNoticeId(query.id)
                ?: throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, "공고 수집 상태 facts가 없습니다. id=${query.id}")
        return readModel.toDetailResult(facts)
    }
}

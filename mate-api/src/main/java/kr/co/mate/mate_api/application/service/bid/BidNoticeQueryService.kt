package kr.co.mate.mate_api.application.service.bid

import kr.co.mate.mate_api.application.port.input.bid.notice.BidNoticeQueryUseCase
import kr.co.mate.mate_api.application.port.input.bid.notice.query.BidNoticeDetailQuery
import kr.co.mate.mate_api.application.port.input.bid.notice.query.BidNoticeListQuery
import kr.co.mate.mate_api.application.port.input.bid.notice.result.BidNoticeDetailResult
import kr.co.mate.mate_api.application.port.input.bid.notice.result.BidNoticeListResult
import kr.co.mate.mate_api.application.port.out.bid.notice.BidNoticeDisplayFactsPort
import kr.co.mate.mate_api.application.port.out.bid.notice.BidNoticeQueryPort
import kr.co.mate.mate_api.application.service.bid.classification.BidNoticeClassificationSelectionQuery
import kr.co.mate.mate_api.application.service.bid.classification.BidNoticeClassificationSelectionResolver
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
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
    private val classificationSelectionResolver: BidNoticeClassificationSelectionResolver,
    private val clock: Clock,
) : BidNoticeQueryUseCase {
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    override fun getBidNotices(query: BidNoticeListQuery): BidNoticeListResult =
        bidNoticeQueryPort
            .findPage(query.toPageQuery(OffsetDateTime.now(clock)))
            .toListResult()

    /** 상세, 표시 상태와 전체 분류 목록을 하나의 반복 가능한 읽기 snapshot에서 조합한다. */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    override fun getBidNotice(query: BidNoticeDetailQuery): BidNoticeDetailResult {
        val selection =
            classificationSelectionResolver.resolve(
                BidNoticeClassificationSelectionQuery(query.id, query.bidClsfcNo),
            )
        val readModel =
            bidNoticeQueryPort.findDetail(query.toDetailPortQuery())
                ?: throw MateException(
                    GlobalErrorCode.RESOURCE_NOT_FOUND,
                    "입찰공고를 찾을 수 없습니다. id=${query.id}",
                )
        val facts =
            bidNoticeDisplayFactsPort.findDisplayFactsByBidNoticeId(query.id)
                ?: throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, "공고 수집 상태 facts가 없습니다. id=${query.id}")
        if (readModel.id != selection.bidNoticeId || readModel.bidType != selection.businessType) {
            throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, "공고 상세와 분류 목록의 identity가 일치하지 않습니다. id=${query.id}")
        }
        return readModel.toDetailResult(facts, selection)
    }
}

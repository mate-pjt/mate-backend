package kr.co.mate.mate_api.application.service.bid

import kr.co.mate.mate_api.application.port.input.bid.adminnotice.detail.AdminBidNoticeDetailQueryUseCase
import kr.co.mate.mate_api.application.port.input.bid.notice.BidNoticeQueryUseCase
import kr.co.mate.mate_api.application.port.input.bid.notice.query.BidNoticeDetailQuery
import kr.co.mate.mate_api.application.port.input.bid.notice.query.BidNoticeListQuery
import kr.co.mate.mate_api.application.port.input.bid.notice.result.BidNoticeDetailResult
import kr.co.mate.mate_api.application.port.input.bid.notice.result.BidNoticeListResult
import kr.co.mate.mate_api.application.port.out.bid.notice.BidNoticeDisplayFactsPort
import kr.co.mate.mate_api.application.port.out.bid.notice.BidNoticeQueryPort
import kr.co.mate.mate_api.application.port.out.bid.notice.PublicBidNoticeListRowQueryPort
import kr.co.mate.mate_api.application.service.bid.classification.BidNoticeClassificationSelection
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
 * 사용자 공고 목록·상세와 관리자 공고 상세를 조회한다.
 *
 * 사용자 요청에서는 공개 여부를 먼저 확인하고, 관리자 요청에서는 공개 전 공고도 읽는다.
 * 이후 저장된 공고 본문과 수집 상태를 같은 상세 결과로 조합한다.
 */
@Service
@Transactional(readOnly = true)
class BidNoticeQueryService(
    private val bidNoticeQueryPort: BidNoticeQueryPort,
    private val publicListRowQueryPort: PublicBidNoticeListRowQueryPort,
    private val bidNoticeDisplayFactsPort: BidNoticeDisplayFactsPort,
    private val publicListRowProjector: PublicBidNoticeListRowProjector,
    private val classificationSelectionResolver: BidNoticeClassificationSelectionResolver,
    private val clock: Clock,
) : BidNoticeQueryUseCase,
    AdminBidNoticeDetailQueryUseCase {
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    override fun getBidNotices(query: BidNoticeListQuery): BidNoticeListResult {
        val requestedAt = OffsetDateTime.now(clock)

        // 화면 종류가 없으면 공고 하나를 한 행으로 유지하고, 지정됐을 때만 분류를 각각 한 행으로 펼친다.
        return query.view?.let {
            val page = publicListRowQueryPort.findPage(query.toPublicRowPageQuery(requestedAt))
            val noticeIds = page.items.mapTo(linkedSetOf()) { item -> item.notice.id }
            val facts = bidNoticeDisplayFactsPort.findDisplayFactsByBidNoticeIds(noticeIds)
            publicListRowProjector.project(page, facts)
        } ?: bidNoticeQueryPort.findPage(query.toPageQuery(requestedAt)).toListResult()
    }

    /** 상세 본문, 수집 상태, 전체 분류 목록을 같은 시점의 데이터로 조합한다. */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    override fun getBidNotice(query: BidNoticeDetailQuery): BidNoticeDetailResult {
        val selection =
            classificationSelectionResolver.resolve(
                BidNoticeClassificationSelectionQuery(query.id, query.bidClsfcNo),
            )
        return readDetail(query, selection)
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    override fun getAdminBidNotice(query: BidNoticeDetailQuery): BidNoticeDetailResult {
        val selection =
            classificationSelectionResolver.resolveForAdmin(
                BidNoticeClassificationSelectionQuery(query.id, query.bidClsfcNo),
            )
        return readDetail(query, selection)
    }

    /**
     * 앞 단계에서 접근 가능 여부와 선택 분류를 확인한 공고의 본문과 수집 상태를 한 응답으로 조합한다.
     *
     * @param query 조회할 내부 공고 ID
     * @param selection 해당 호출 경계에 맞게 검증된 공고 업무 유형과 분류 선택
     * @return 공고 본문, 수집 상태, 분류 선택이 서로 같은 공고를 가리키는 상세 결과
     */
    private fun readDetail(
        query: BidNoticeDetailQuery,
        selection: BidNoticeClassificationSelection,
    ): BidNoticeDetailResult {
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

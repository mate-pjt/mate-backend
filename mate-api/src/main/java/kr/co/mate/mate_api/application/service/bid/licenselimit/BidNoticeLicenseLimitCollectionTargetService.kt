package kr.co.mate.mate_api.application.service.bid.licenselimit

import kr.co.mate.mate_api.application.port.input.bid.licenselimit.BidNoticeLicenseLimitCollectionReason
import kr.co.mate.mate_api.application.port.input.bid.licenselimit.BidNoticeLicenseLimitCollectionTargetItem
import kr.co.mate.mate_api.application.port.input.bid.licenselimit.BidNoticeLicenseLimitCollectionTargetQuery
import kr.co.mate.mate_api.application.port.input.bid.licenselimit.BidNoticeLicenseLimitCollectionTargetResult
import kr.co.mate.mate_api.application.port.input.bid.licenselimit.BidNoticeLicenseLimitCollectionTargetUseCase
import kr.co.mate.mate_api.application.port.out.bid.licenselimit.BidNoticeLicenseLimitCollectionTargetPort
import kr.co.mate.mate_api.application.port.out.bid.licenselimit.query.BidNoticeLicenseLimitCollectionTargetReadQuery
import kr.co.mate.mate_api.application.port.out.bid.licenselimit.result.BidNoticeLicenseLimitCollectionTargetReadModel
import kr.co.mate.mate_api.application.port.out.bid.licenselimit.result.BidNoticeLicenseLimitCollectionTargetReadReason
import kr.co.mate.mate_api.application.port.out.bid.licenselimit.result.BidNoticeLicenseLimitCollectionTargetReadResult
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/**
 * Airflow가 면허제한 API를 호출할 공고 목록 조회를 조립하는 application service다.
 *
 * web 요청 조건을 persistence 조회 조건으로 넘기고, DB read model을 API용 application result로 정리한다.
 */
@Service
@Transactional(readOnly = true)
class BidNoticeLicenseLimitCollectionTargetService(
    private val targetPort: BidNoticeLicenseLimitCollectionTargetPort,
) : BidNoticeLicenseLimitCollectionTargetUseCase {
    /**
     * 저장된 공고와 면허제한 수집 상태를 기준으로 다음 수집 대상 공고를 조회한다.
     */
    override fun getTargets(query: BidNoticeLicenseLimitCollectionTargetQuery): BidNoticeLicenseLimitCollectionTargetResult =
        targetPort
            .findTargets(query.toReadQuery())
            .toResult()
}

private fun BidNoticeLicenseLimitCollectionTargetQuery.toReadQuery(): BidNoticeLicenseLimitCollectionTargetReadQuery =
    BidNoticeLicenseLimitCollectionTargetReadQuery(
        mode = mode,
        bidType = bidType,
        fromBidNoticeDate = fromBidNoticeDate,
        toBidNoticeDate = toBidNoticeDate,
        onlyOpen = onlyOpen,
        includeFailed = includeFailed,
        limit = limit,
    )

private fun BidNoticeLicenseLimitCollectionTargetReadResult.toResult(): BidNoticeLicenseLimitCollectionTargetResult =
    BidNoticeLicenseLimitCollectionTargetResult(
        items = items.map { it.toItem() },
        totalCandidateCount = totalCandidateCount,
    )

private fun BidNoticeLicenseLimitCollectionTargetReadModel.toItem(): BidNoticeLicenseLimitCollectionTargetItem =
    BidNoticeLicenseLimitCollectionTargetItem(
        bidNoticeId = bidNoticeId,
        bidNtceNo = bidNtceNo,
        bidNtceOrd = bidNtceOrd,
        businessType = businessType,
        bidNoticeName = bidNoticeName,
        bidNoticeDate = bidNoticeDate,
        bidCloseDate = bidCloseDate,
        collectionReason = collectionReason.toCollectionReason(),
    )

private fun BidNoticeLicenseLimitCollectionTargetReadReason.toCollectionReason(): BidNoticeLicenseLimitCollectionReason =
    when (this) {
        BidNoticeLicenseLimitCollectionTargetReadReason.LICENSE_LIMIT_NOT_COLLECTED ->
            BidNoticeLicenseLimitCollectionReason.LICENSE_LIMIT_NOT_COLLECTED
        BidNoticeLicenseLimitCollectionTargetReadReason.LICENSE_LIMIT_FAILED ->
            BidNoticeLicenseLimitCollectionReason.LICENSE_LIMIT_FAILED
    }

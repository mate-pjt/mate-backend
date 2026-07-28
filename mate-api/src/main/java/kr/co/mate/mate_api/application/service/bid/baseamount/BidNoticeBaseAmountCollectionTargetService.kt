package kr.co.mate.mate_api.application.service.bid.baseamount

import kr.co.mate.mate_api.application.port.input.bid.baseamount.BidNoticeBaseAmountCollectionTargetItem
import kr.co.mate.mate_api.application.port.input.bid.baseamount.BidNoticeBaseAmountCollectionTargetQuery
import kr.co.mate.mate_api.application.port.input.bid.baseamount.BidNoticeBaseAmountCollectionTargetResult
import kr.co.mate.mate_api.application.port.input.bid.baseamount.BidNoticeBaseAmountCollectionTargetUseCase
import kr.co.mate.mate_api.application.port.out.bid.baseamount.BidNoticeBaseAmountCollectionTargetPort
import kr.co.mate.mate_api.application.port.out.bid.baseamount.query.BidNoticeBaseAmountCollectionTargetReadQuery
import kr.co.mate.mate_api.application.port.out.bid.baseamount.result.BidNoticeBaseAmountCollectionTargetReadModel
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import kr.co.mate.mate_api.global.logging.AppLog
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.OffsetDateTime
import java.time.format.DateTimeFormatter

/** 만료 상태를 정리하고 Airflow가 호출할 기초금액/A 단건 재확인 대상을 반환한다. */
@Service
class BidNoticeBaseAmountCollectionTargetService(
    private val targetPort: BidNoticeBaseAmountCollectionTargetPort,
    private val clock: Clock,
) : BidNoticeBaseAmountCollectionTargetUseCase {
    @Transactional
    override fun getTargets(query: BidNoticeBaseAmountCollectionTargetQuery): BidNoticeBaseAmountCollectionTargetResult {
        if (query.limit !in 1..BidNoticeBaseAmountCollectionTargetQuery.MAX_LIMIT) {
            throw MateException(
                GlobalErrorCode.INVALID_INPUT_VALUE,
                "limit은 1 이상 ${BidNoticeBaseAmountCollectionTargetQuery.MAX_LIMIT} 이하여야 합니다.",
            )
        }
        val result =
            targetPort.refreshAndFindTargets(
                BidNoticeBaseAmountCollectionTargetReadQuery(
                    currentAt = OffsetDateTime.now(clock),
                    limit = query.limit,
                ),
            )
        if (result.missingBidEndDateCount > 0) {
            AppLog.warn(
                log,
                "BASE_AMOUNT_RECHECK_MISSING_BID_END_DATE",
                "마감일이 없어 기초금액 재확인 대상에서 제외한 활성 공고가 있습니다. " +
                    "missingCount=${result.missingBidEndDateCount}",
            )
        }
        return BidNoticeBaseAmountCollectionTargetResult(result.items.map { it.toItem() })
    }

    private fun BidNoticeBaseAmountCollectionTargetReadModel.toItem(): BidNoticeBaseAmountCollectionTargetItem =
        BidNoticeBaseAmountCollectionTargetItem(
            requestKey =
                "BASE_AMOUNT_RECHECK:${targetType.name}:$bidNoticeId:" +
                    DateTimeFormatter.ISO_INSTANT.format(nextCheckAt),
            bidNoticeId = bidNoticeId,
            bidNtceNo = bidNtceNo,
            bidNtceOrd = bidNtceOrd,
            bidEndDate = bidEndDate,
            nextCheckAt = nextCheckAt,
            targetType = targetType,
        )

    private companion object {
        private val log = LoggerFactory.getLogger(BidNoticeBaseAmountCollectionTargetService::class.java)
    }
}

package kr.co.mate.mate_api.application.service.bid.baseamount

import kr.co.mate.mate_api.application.port.input.bid.baseamount.BidNoticeAValueComponentReprocessResult
import kr.co.mate.mate_api.application.port.out.bid.baseamount.BidNoticeAValueComponentReprocessClaim
import kr.co.mate.mate_api.application.port.out.bid.baseamount.BidNoticeAValueComponentReviewPort
import kr.co.mate.mate_api.application.port.out.bid.baseamount.command.BidNoticeAValueComponentReprocessFinalizeCommand
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.time.OffsetDateTime

/** 재처리 claim, batch 결과, 실패와 수동 retry를 각각 짧은 원자적 변경으로 확정한다. */
@Service
class BidNoticeAValueComponentReprocessFinalizer(
    private val reviewPort: BidNoticeAValueComponentReviewPort,
) {
    @Transactional
    fun claimNextBatch(currentAt: OffsetDateTime): BidNoticeAValueComponentReprocessClaim? = reviewPort.claimNextBatch(currentAt)

    @Transactional
    fun finalizeBatch(command: BidNoticeAValueComponentReprocessFinalizeCommand): Boolean = reviewPort.finalizeBatch(command)

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    fun recordTransientFailure(
        requestId: Long,
        previousFailureCount: Int,
        failedAt: OffsetDateTime,
        errorCode: String,
        errorMessage: String,
    ) {
        reviewPort.recordTransientFailure(requestId, previousFailureCount, failedAt, errorCode, errorMessage)
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    fun recordPermanentFailure(
        requestId: Long,
        failedAt: OffsetDateTime,
        errorCode: String,
        errorMessage: String,
    ) {
        reviewPort.recordPermanentFailure(requestId, failedAt, errorCode, errorMessage)
    }

    @Transactional
    fun retry(
        requestId: Long,
        retriedAt: OffsetDateTime,
    ): BidNoticeAValueComponentReprocessResult = reviewPort.retry(requestId, retriedAt)
}

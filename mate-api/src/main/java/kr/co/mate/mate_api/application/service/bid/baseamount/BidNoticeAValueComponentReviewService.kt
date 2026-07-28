package kr.co.mate.mate_api.application.service.bid.baseamount

import kr.co.mate.mate_api.application.port.input.bid.baseamount.BidNoticeAValueComponentApproveCommand
import kr.co.mate.mate_api.application.port.input.bid.baseamount.BidNoticeAValueComponentRejectCommand
import kr.co.mate.mate_api.application.port.input.bid.baseamount.BidNoticeAValueComponentReviewResult
import kr.co.mate.mate_api.application.port.input.bid.baseamount.BidNoticeAValueComponentReviewUseCase
import kr.co.mate.mate_api.application.port.out.bid.baseamount.BidNoticeAValueComponentReviewPort
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.OffsetDateTime

/** A 구성항목 후보를 조회하고 승인 또는 거절한다. */
@Service
@Transactional(readOnly = true)
class BidNoticeAValueComponentReviewService(
    private val reviewPort: BidNoticeAValueComponentReviewPort,
    private val clock: Clock,
) : BidNoticeAValueComponentReviewUseCase {
    override fun getReviewTargets(limit: Int): List<BidNoticeAValueComponentReviewResult> {
        if (limit !in 1..MAX_LIMIT) {
            throw MateException(GlobalErrorCode.INVALID_INPUT_VALUE, "limit은 1 이상 500 이하여야 합니다.")
        }
        return reviewPort.findReviewTargets(limit)
    }

    @Transactional
    override fun approve(command: BidNoticeAValueComponentApproveCommand): BidNoticeAValueComponentReviewResult =
        try {
            reviewPort.approve(command, OffsetDateTime.now(clock))
        } catch (_: DataIntegrityViolationException) {
            throw MateException(
                GlobalErrorCode.INVALID_INPUT_VALUE,
                "A 구성항목 코드 또는 적용 기간이 기존 승인 정의와 겹칩니다.",
            )
        }

    @Transactional
    override fun reject(command: BidNoticeAValueComponentRejectCommand): BidNoticeAValueComponentReviewResult =
        reviewPort.reject(command.definitionId, OffsetDateTime.now(clock))

    private companion object {
        private const val MAX_LIMIT = 500
    }
}

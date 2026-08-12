package kr.co.mate.mate_api.application.service.bid.bidresult

import kr.co.mate.mate_api.application.port.out.bid.bidresult.BidNoticeResultOperationSnapshot
import kr.co.mate.mate_api.application.port.out.bid.bidresult.BidNoticeResultPayloadSummary
import kr.co.mate.mate_api.application.port.out.bid.bidresult.BidNoticeResultPhaseSnapshot
import kr.co.mate.mate_api.application.port.out.bid.bidresult.BidNoticeResultTargetOutcomeSummary
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperationStatus
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

class BidNoticeResultStagePolicyTest {
    private val policy = BidNoticeResultStagePolicy()

    @Test
    @DisplayName("summary workload가 없으면 detail target 확정과 완료가 모두 불가능하다")
    fun evaluate_noSummaryWorkload_returnsBothStagesNotReady() {
        val decision = policy.evaluate(snapshot())

        assertThat(decision.readyToFinalizeDetailTargets).isFalse()
        assertThat(decision.detailTargetsFinalized).isFalse()
        assertThat(decision.readyToComplete).isFalse()
    }

    @Test
    @DisplayName("0건 recheck marker는 명시적인 summary workload로 취급한다")
    fun evaluate_zeroRecheckMarkerAndNoPending_returnsReadyToFinalize() {
        val decision = policy.evaluate(snapshot(recheckMarkerSelectedTargetCount = 0))

        assertThat(decision.readyToFinalizeDetailTargets).isTrue()
        assertThat(decision.readyToComplete).isFalse()
    }

    @Test
    @DisplayName("summary Job이 terminal이면 실패 상태여도 detail target을 확정할 수 있다")
    fun evaluate_failedSummaryPayloadAndNoPending_returnsReadyToFinalize() {
        val summary = phase(payloads = payloads(source = 1, failed = 1))

        val decision = policy.evaluate(snapshot(summary = summary, failureEvidenceCount = 1))

        assertThat(decision.readyToFinalizeDetailTargets).isTrue()
    }

    @Test
    @DisplayName("detail marker가 0건을 확정하고 pending이 없으면 완료할 수 있다")
    fun evaluate_zeroDetailMarkerAndNoPending_returnsReadyToComplete() {
        val decision = policy.evaluate(snapshot(detailMarkerSelectedTargetCount = 0))

        assertThat(decision.detailTargetsFinalized).isTrue()
        assertThat(decision.readyToComplete).isTrue()
    }

    @Test
    @DisplayName("detail marker가 있어도 기대 page 불변식 위반이 있으면 완료할 수 없다")
    fun evaluate_expectedPageViolation_returnsNotReadyToComplete() {
        val decision = policy.evaluate(snapshot(detailMarkerSelectedTargetCount = 0, expectedPageInvariantViolationCount = 1))

        assertThat(decision.readyToComplete).isFalse()
    }

    @Test
    @DisplayName("실패 근거가 없으면 완료 상태는 COMPLETED다")
    fun completionStatus_noFailureEvidence_returnsCompleted() {
        val status = policy.completionStatus(snapshot(detailMarkerSelectedTargetCount = 0, durableBusinessEvidenceCount = 1))

        assertThat(status).isEqualTo(NaraCollectionRunOperationStatus.COMPLETED)
    }

    @Test
    @DisplayName("정상 업무 근거와 실패 근거가 함께 있으면 PARTIALLY_FAILED다")
    fun completionStatus_businessAndFailureEvidence_returnsPartiallyFailed() {
        val status =
            policy.completionStatus(
                snapshot(detailMarkerSelectedTargetCount = 0, durableBusinessEvidenceCount = 1, failureEvidenceCount = 1),
            )

        assertThat(status).isEqualTo(NaraCollectionRunOperationStatus.PARTIALLY_FAILED)
    }

    @Test
    @DisplayName("정상 업무 근거 없이 실패 근거만 있으면 FAILED다")
    fun completionStatus_onlyFailureEvidence_returnsFailed() {
        val status = policy.completionStatus(snapshot(detailMarkerSelectedTargetCount = 0, failureEvidenceCount = 1))

        assertThat(status).isEqualTo(NaraCollectionRunOperationStatus.FAILED)
    }

    @Test
    @DisplayName("완료 가능하지 않은 snapshot의 완료 상태 계산은 C007이다")
    fun completionStatus_notReady_throwsResourceConflict() {
        val exception = assertThrows<MateException> { policy.completionStatus(snapshot()) }

        assertThat(exception.errorCode).isEqualTo(GlobalErrorCode.RESOURCE_CONFLICT)
    }

    @Test
    @DisplayName("marker 선택 수와 저장 target 수가 다르면 C006이다")
    fun evaluate_markerTargetCountMismatch_throwsInternalServerError() {
        val exception =
            assertThrows<MateException> {
                policy.evaluate(
                    snapshot(
                        detailMarkerSelectedTargetCount = 1,
                        detail = phase(targets = targets(selected = 0)),
                    ),
                )
            }

        assertThat(exception.errorCode).isEqualTo(GlobalErrorCode.INTERNAL_SERVER_ERROR)
    }

    @Test
    @DisplayName("단계별 payload 합계와 전체 payload 합계가 다르면 C006이다")
    fun evaluate_payloadTotalMismatch_throwsInternalServerError() {
        val exception =
            assertThrows<MateException> {
                policy.evaluate(snapshot(totalPayloads = payloads(source = 1, processed = 1)))
            }

        assertThat(exception.errorCode).isEqualTo(GlobalErrorCode.INTERNAL_SERVER_ERROR)
    }

    @Test
    @DisplayName("실패 item 수가 전체 item 수보다 크면 C006이다")
    fun evaluate_failedItemsGreaterThanItems_throwsInternalServerError() {
        val exception = assertThrows<MateException> { policy.evaluate(snapshot(itemCount = 1, failedItemCount = 2)) }

        assertThat(exception.errorCode).isEqualTo(GlobalErrorCode.INTERNAL_SERVER_ERROR)
    }

    private fun snapshot(
        recheckMarkerSelectedTargetCount: Long? = null,
        detailMarkerSelectedTargetCount: Long? = null,
        summary: BidNoticeResultPhaseSnapshot = phase(),
        detail: BidNoticeResultPhaseSnapshot = phase(),
        totalPayloads: BidNoticeResultPayloadSummary =
            payloads(
                source = summary.payloads.sourcePayloadCount + detail.payloads.sourcePayloadCount,
                pending = summary.payloads.pendingPayloadCount + detail.payloads.pendingPayloadCount,
                processed = summary.payloads.processedPayloadCount + detail.payloads.processedPayloadCount,
                partial = summary.payloads.partiallyProcessedPayloadCount + detail.payloads.partiallyProcessedPayloadCount,
                failed = summary.payloads.failedPayloadCount + detail.payloads.failedPayloadCount,
            ),
        itemCount: Long = 0,
        failedItemCount: Long = 0,
        durableBusinessEvidenceCount: Long = 0,
        failureEvidenceCount: Long = 0,
        expectedPageInvariantViolationCount: Long = 0,
    ) = BidNoticeResultOperationSnapshot(
        recheckMarkerSelectedTargetCount,
        detailMarkerSelectedTargetCount,
        summary,
        detail,
        totalPayloads,
        itemCount,
        failedItemCount,
        durableBusinessEvidenceCount,
        failureEvidenceCount,
        0,
        expectedPageInvariantViolationCount,
    )

    private fun phase(
        targets: BidNoticeResultTargetOutcomeSummary = targets(),
        payloads: BidNoticeResultPayloadSummary = payloads(),
    ) = BidNoticeResultPhaseSnapshot(targets, payloads)

    private fun targets(
        selected: Long = 0,
        pending: Long = 0,
        received: Long = 0,
        noData: Long = 0,
        failed: Long = 0,
        deleted: Long = 0,
    ) = BidNoticeResultTargetOutcomeSummary(selected, pending, received, noData, failed, deleted)

    private fun payloads(
        source: Long = 0,
        pending: Long = 0,
        processed: Long = 0,
        partial: Long = 0,
        failed: Long = 0,
    ) = BidNoticeResultPayloadSummary(source, pending, processed, partial, failed)
}

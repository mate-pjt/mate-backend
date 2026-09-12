package kr.co.mate.mate_api.application.service.bid.collectionrun

import kr.co.mate.mate_api.application.port.input.bid.collectionrun.NaraCollectionRunOperationReadinessQuery
import kr.co.mate.mate_api.application.port.out.bid.baseamount.BidNoticeBaseAmountCollectionRunTargetPort
import kr.co.mate.mate_api.application.port.out.bid.bidresult.BidNoticeResultOperationSnapshot
import kr.co.mate.mate_api.application.port.out.bid.bidresult.BidNoticeResultPayloadSummary
import kr.co.mate.mate_api.application.port.out.bid.bidresult.BidNoticeResultPhaseSnapshot
import kr.co.mate.mate_api.application.port.out.bid.bidresult.BidNoticeResultReadinessPort
import kr.co.mate.mate_api.application.port.out.bid.bidresult.BidNoticeResultTargetOutcomeSummary
import kr.co.mate.mate_api.application.port.out.bid.collectionrun.NaraCollectionRunOperationReadinessContextPort
import kr.co.mate.mate_api.application.port.out.bid.collectionrun.NaraCollectionRunPort
import kr.co.mate.mate_api.application.port.out.bid.collectionrun.result.NaraCollectionRunOperationReadinessContext
import kr.co.mate.mate_api.application.port.out.bid.purchaseitem.BidNoticePurchaseItemCollectionPort
import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.NaraSourcePayloadJobReadinessPort
import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.query.NaraSourcePayloadJobReadinessQuery
import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.result.NaraSourcePayloadJobReadinessResult
import kr.co.mate.mate_api.application.service.bid.bidresult.BidNoticeResultStagePolicy
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperation
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.mockito.Mockito.mock
import org.mockito.Mockito.`when`
import java.time.Clock

class NaraCollectionRunBidResultReadinessTest {
    private val runPort = mock(NaraCollectionRunPort::class.java)
    private val contextPort = mock(NaraCollectionRunOperationReadinessContextPort::class.java)
    private val baseAmountPort = mock(BidNoticeBaseAmountCollectionRunTargetPort::class.java)
    private val purchaseItemPort = mock(BidNoticePurchaseItemCollectionPort::class.java)
    private val jobReadinessPort = mock(NaraSourcePayloadJobReadinessPort::class.java)
    private val bidResultReadinessPort = mock(BidNoticeResultReadinessPort::class.java)
    private val service =
        NaraCollectionRunService(
            runPort,
            mock(NaraCollectionRunOperationPublicationCoordinator::class.java),
            contextPort,
            baseAmountPort,
            purchaseItemPort,
            jobReadinessPort,
            bidResultReadinessPort,
            BidNoticeResultStagePolicy(),
            Clock.systemUTC(),
            mock(kr.co.mate.mate_api.application.service.bid.collectioncoverage.NaraCollectionCoverageService::class.java),
            mock(kr.co.mate.mate_api.application.port.out.bid.collectionrange.NaraRangeWriteLinkagePort::class.java),
            mock(kr.co.mate.mate_api.application.service.bid.collectionrange.NaraRangeWriteFenceService::class.java),
        )

    @Test
    @DisplayName("detail 0건 marker가 있고 pending이 없으면 BID_RESULT는 완료 준비 상태다")
    fun getReadiness_zeroDetailMarker_returnsReadyToComplete() {
        stub(snapshot(detailMarker = 0), readiness())

        val result = service.getReadiness(query())

        assertThat(result.readyToComplete).isTrue()
        assertThat(result.bidResultStage?.detailTargetsFinalized).isTrue()
        assertThat(result.bidResultStage?.selectedDetailTargetCount).isZero()
        assertThat(result.targetSummary).isNull()
    }

    @Test
    @DisplayName("recheck 0건 marker만 있으면 detail 확정 가능하지만 complete는 아직 불가능하다")
    fun getReadiness_zeroRecheckMarker_returnsReadyToFinalizeOnly() {
        stub(snapshot(recheckMarker = 0), readiness())

        val result = service.getReadiness(query())

        assertThat(result.readyToComplete).isFalse()
        assertThat(result.bidResultStage?.readyToFinalizeDetailTargets).isTrue()
        assertThat(result.bidResultStage?.detailTargetsFinalized).isFalse()
    }

    @Test
    @DisplayName("공통 Job 집계와 BID_RESULT 전용 집계가 다르면 C006이다")
    fun getReadiness_jobAggregateMismatch_throwsInternalServerError() {
        stub(snapshot(detailMarker = 0), readiness(total = 1, pending = 1))

        val exception = assertThrows<MateException> { service.getReadiness(query()) }

        assertThat(exception.errorCode).isEqualTo(GlobalErrorCode.INTERNAL_SERVER_ERROR)
    }

    @Test
    @DisplayName("detail marker count와 target count 불일치는 readiness에서도 C006이다")
    fun getReadiness_detailMarkerTargetMismatch_throwsInternalServerError() {
        val invalid =
            snapshot(detailMarker = 1).copy(
                detail = phase(targets = targets(selected = 0)),
            )
        stub(invalid, readiness())

        val exception = assertThrows<MateException> { service.getReadiness(query()) }

        assertThat(exception.errorCode).isEqualTo(GlobalErrorCode.INTERNAL_SERVER_ERROR)
    }

    private fun stub(
        snapshot: BidNoticeResultOperationSnapshot,
        readiness: NaraSourcePayloadJobReadinessResult,
    ) {
        `when`(contextPort.findContext(1, NaraCollectionRunOperation.BID_RESULT)).thenReturn(
            NaraCollectionRunOperationReadinessContext(1, NaraCollectionRunOperation.BID_RESULT, 0),
        )
        `when`(
            jobReadinessPort.findReadiness(
                NaraSourcePayloadJobReadinessQuery(1, NaraCollectionRunOperation.BID_RESULT),
            ),
        ).thenReturn(readiness)
        `when`(bidResultReadinessPort.findSnapshot(1)).thenReturn(snapshot)
    }

    private fun query() = NaraCollectionRunOperationReadinessQuery(1, NaraCollectionRunOperation.BID_RESULT)

    private fun readiness(
        total: Long = 0,
        pending: Long = 0,
    ) = NaraSourcePayloadJobReadinessResult(total, pending, 0, 0, 0, 0, 0, 0, 0, 0, 0)

    private fun snapshot(
        recheckMarker: Long? = null,
        detailMarker: Long? = null,
    ) = BidNoticeResultOperationSnapshot(
        recheckMarker,
        detailMarker,
        phase(),
        phase(),
        payloads(),
        0,
        0,
        0,
        0,
        0,
        0,
    )

    private fun phase(
        targets: BidNoticeResultTargetOutcomeSummary = targets(),
        payloads: BidNoticeResultPayloadSummary = payloads(),
    ) = BidNoticeResultPhaseSnapshot(targets, payloads)

    private fun targets(selected: Long = 0) = BidNoticeResultTargetOutcomeSummary(selected, 0, 0, 0, 0, 0)

    private fun payloads() = BidNoticeResultPayloadSummary(0, 0, 0, 0, 0)
}

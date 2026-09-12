package kr.co.mate.mate_api.application.service.bid.collectionrun

import kr.co.mate.mate_api.application.port.input.bid.collectionrun.NaraCollectionRunOperationReadinessQuery
import kr.co.mate.mate_api.application.port.out.bid.baseamount.BidNoticeBaseAmountCollectionRunOutcomeSummary
import kr.co.mate.mate_api.application.port.out.bid.baseamount.BidNoticeBaseAmountCollectionRunTargetPort
import kr.co.mate.mate_api.application.port.out.bid.bidresult.BidNoticeResultReadinessPort
import kr.co.mate.mate_api.application.port.out.bid.collectionrun.NaraCollectionRunOperationReadinessContextPort
import kr.co.mate.mate_api.application.port.out.bid.collectionrun.NaraCollectionRunPort
import kr.co.mate.mate_api.application.port.out.bid.collectionrun.result.NaraCollectionRunOperationReadinessContext
import kr.co.mate.mate_api.application.port.out.bid.purchaseitem.BidNoticePurchaseItemCollectionPort
import kr.co.mate.mate_api.application.port.out.bid.purchaseitem.PurchaseItemTargetSummary
import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.NaraSourcePayloadJobReadinessPort
import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.query.NaraSourcePayloadJobReadinessQuery
import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.result.NaraSourcePayloadJobReadinessResult
import kr.co.mate.mate_api.application.service.bid.bidresult.BidNoticeResultStagePolicy
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperation
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.EnumSource
import org.junit.jupiter.params.provider.MethodSource
import org.junit.jupiter.params.provider.ValueSource
import org.mockito.Mockito.mock
import org.mockito.Mockito.`when`
import java.time.Clock
import java.util.stream.Stream

class NaraCollectionRunReadinessServiceTest {
    private val collectionRunPort: NaraCollectionRunPort = mock()

    @Test
    @DisplayName("처리 중인 공고 목록 Job 집계와 조회 조건을 그대로 반환한다")
    fun getReadiness_pendingBidNoticeList_returnsNotReadyAndMapsAggregate() {
        var capturedContextOperation: NaraCollectionRunOperation? = null
        var capturedReadinessQuery: NaraSourcePayloadJobReadinessQuery? = null
        val service =
            service(
                context = { collectionRunId, operation ->
                    capturedContextOperation = operation
                    context(collectionRunId, operation, noticeCount = 2)
                },
                readiness = { query ->
                    capturedReadinessQuery = query
                    aggregate(
                        totalCount = 4,
                        pendingCount = 1,
                        processedCount = 1,
                        partiallyProcessedCount = 1,
                        failedCount = 1,
                        terminalCount = 3,
                        itemCount = 20,
                        failedItemCount = 3,
                    )
                },
            )

        val result = service.getReadiness(query(NaraCollectionRunOperation.BID_NOTICE_LIST))

        assertThat(capturedContextOperation).isEqualTo(NaraCollectionRunOperation.BID_NOTICE_LIST)
        assertThat(capturedReadinessQuery)
            .isEqualTo(NaraSourcePayloadJobReadinessQuery(COLLECTION_RUN_ID, NaraCollectionRunOperation.BID_NOTICE_LIST))
        assertThat(result.collectionRunId).isEqualTo(COLLECTION_RUN_ID)
        assertThat(result.operation).isEqualTo(NaraCollectionRunOperation.BID_NOTICE_LIST)
        assertThat(result.sourcePayloadCount).isEqualTo(4)
        assertThat(result.pendingPayloadCount).isEqualTo(1)
        assertThat(result.processedPayloadCount).isEqualTo(1)
        assertThat(result.partiallyProcessedPayloadCount).isEqualTo(1)
        assertThat(result.failedPayloadCount).isEqualTo(1)
        assertThat(result.itemCount).isEqualTo(20)
        assertThat(result.failedItemCount).isEqualTo(3)
        assertThat(result.readyToComplete).isFalse()
    }

    @Test
    @DisplayName("공고 목록 Job이 없으면 공고가 없어도 완료 준비 상태가 아니다")
    fun getReadiness_bidNoticeListWithoutJob_returnsNotReady() {
        val service = service(noticeCount = 0, aggregate = aggregate())

        val result = service.getReadiness(query(NaraCollectionRunOperation.BID_NOTICE_LIST))

        assertThat(result.readyToComplete).isFalse()
    }

    @Test
    @DisplayName("공고 목록의 0건 원문 Job이 종료됐으면 완료 준비 상태다")
    fun getReadiness_terminalEmptyBidNoticeListJob_returnsReady() {
        val service =
            service(
                noticeCount = 0,
                aggregate = aggregate(totalCount = 1, processedCount = 1, terminalCount = 1),
            )

        val result = service.getReadiness(query(NaraCollectionRunOperation.BID_NOTICE_LIST))

        assertThat(result.sourcePayloadCount).isEqualTo(1)
        assertThat(result.itemCount).isZero()
        assertThat(result.readyToComplete).isTrue()
    }

    @Test
    @DisplayName("구매품목 target 집계는 skipped를 포함한 선택 대상 등식을 검증한다")
    fun getReadiness_purchaseItemTargetSummary_includesSkippedInSelectedEquation() {
        val service =
            service(
                noticeCount = 7,
                aggregate = aggregate(totalCount = 3, processedCount = 3, terminalCount = 3),
                purchaseItemTargetSummary = PurchaseItemTargetSummary(7, 2, 1, 3, 1),
            )

        val result = service.getReadiness(query(NaraCollectionRunOperation.PURCHASE_ITEM))

        assertThat(result.targetSummary?.selectedTargetCount).isEqualTo(7)
        assertThat(result.targetSummary?.sourcePayloadReceivedTargetCount).isEqualTo(2)
        assertThat(result.targetSummary?.externalCallFailedTargetCount).isEqualTo(1)
        assertThat(result.targetSummary?.skippedTargetCount).isEqualTo(3)
        assertThat(result.targetSummary?.missingTargetCount).isEqualTo(1)
        assertThat(result.readyToComplete).isFalse()
    }

    @Test
    @DisplayName("구매품목 target 집계가 skipped 포함 등식과 다르면 내부 오류로 거부한다")
    fun getReadiness_purchaseItemTargetSummaryWithInvalidEquation_throwsInternalError() {
        val service =
            service(
                noticeCount = 8,
                aggregate = aggregate(totalCount = 3, processedCount = 3, terminalCount = 3),
                purchaseItemTargetSummary = PurchaseItemTargetSummary(8, 2, 1, 3, 1),
            )

        assertInternalError { service.getReadiness(query(NaraCollectionRunOperation.PURCHASE_ITEM)) }
    }

    @Test
    @DisplayName("최종 실패 Job만 있어도 처리는 종료됐으므로 조회는 완료 준비 상태를 반환한다")
    fun getReadiness_terminalFailedBidNoticeListJob_returnsReadyWithFailureCounts() {
        val service =
            service(
                noticeCount = 1,
                aggregate =
                    aggregate(
                        totalCount = 1,
                        failedCount = 1,
                        terminalCount = 1,
                        itemCount = 2,
                        failedItemCount = 2,
                    ),
            )

        val result = service.getReadiness(query(NaraCollectionRunOperation.BID_NOTICE_LIST))

        assertThat(result.failedPayloadCount).isEqualTo(1)
        assertThat(result.failedItemCount).isEqualTo(2)
        assertThat(result.readyToComplete).isTrue()
    }

    @ParameterizedTest
    @EnumSource(
        value = NaraCollectionRunOperation::class,
        names = ["LICENSE_LIMIT", "PARTICIPATION_REGION"],
    )
    @DisplayName("기준 공고와 Job이 모두 없는 후속 작업은 완료 준비 상태다")
    fun getReadiness_emptyEnrichmentWithoutJob_returnsReady(operation: NaraCollectionRunOperation) {
        val service = service(noticeCount = 0, aggregate = aggregate())

        val result = service.getReadiness(query(operation))

        assertThat(result.readyToComplete).isTrue()
    }

    @ParameterizedTest
    @EnumSource(
        value = NaraCollectionRunOperation::class,
        names = ["LICENSE_LIMIT", "PARTICIPATION_REGION"],
    )
    @DisplayName("기준 공고가 있는데 후속 Job이 없으면 완료 준비 상태가 아니다")
    fun getReadiness_enrichmentNoticeWithoutJob_returnsNotReady(operation: NaraCollectionRunOperation) {
        val service = service(noticeCount = 1, aggregate = aggregate())

        val result = service.getReadiness(query(operation))

        assertThat(result.readyToComplete).isFalse()
    }

    @ParameterizedTest
    @MethodSource("emptyEnrichmentContradictions")
    @DisplayName("기준 공고가 없는 후속 작업에 Job이 있으면 상태와 관계없이 내부 오류로 거부한다")
    fun getReadiness_emptyEnrichmentWithJob_throwsInternalError(
        operation: NaraCollectionRunOperation,
        aggregate: NaraSourcePayloadJobReadinessResult,
    ) {
        val service = service(noticeCount = 0, aggregate = aggregate)

        assertInternalError { service.getReadiness(query(operation)) }
    }

    @ParameterizedTest
    @ValueSource(longs = [0, -1, Long.MIN_VALUE])
    @DisplayName("양수가 아닌 수집 실행 ID는 입력 오류로 거부하고 저장소를 조회하지 않는다")
    fun getReadiness_nonPositiveCollectionRunId_throwsInvalidInput(collectionRunId: Long) {
        var contextCalled = false
        var readinessCalled = false
        val service =
            service(
                context = { _, _ ->
                    contextCalled = true
                    null
                },
                readiness = {
                    readinessCalled = true
                    aggregate()
                },
            )

        assertInvalidInput {
            service.getReadiness(
                NaraCollectionRunOperationReadinessQuery(collectionRunId, NaraCollectionRunOperation.BID_NOTICE_LIST),
            )
        }
        assertThat(contextCalled).isFalse()
        assertThat(readinessCalled).isFalse()
    }

    @Test
    @DisplayName("기초금액은 Run 공고 수와 관계없이 Job이 없으면 완료 준비 상태가 아니다")
    fun getReadiness_baseAmountWithoutJob_returnsNotReady() {
        val service = service(noticeCount = 10, aggregate = aggregate())

        val result = service.getReadiness(query(NaraCollectionRunOperation.BASE_AMOUNT))

        assertThat(result.readyToComplete).isFalse()
    }

    @Test
    @DisplayName("기초금액 Job이 하나라도 처리 중이면 완료 준비 상태가 아니다")
    fun getReadiness_baseAmountWithPendingJob_returnsNotReady() {
        val service =
            service(
                noticeCount = 0,
                aggregate = aggregate(totalCount = 2, pendingCount = 1, processedCount = 1, terminalCount = 1),
            )

        val result = service.getReadiness(query(NaraCollectionRunOperation.BASE_AMOUNT))

        assertThat(result.readyToComplete).isFalse()
        assertThat(result.pendingPayloadCount).isEqualTo(1)
    }

    @Test
    @DisplayName("자동 기초금액 snapshot에 미도착 대상이 있으면 완료 준비 상태가 아니다")
    fun getReadiness_automaticBaseAmountWithMissingTarget_returnsNotReady() {
        val service =
            service(
                noticeCount = 0,
                aggregate = aggregate(totalCount = 1, processedCount = 1, terminalCount = 1),
                targetSummary = outcomeSummary(selected = 2, sourcePayload = 1, externalFailure = 0),
            )

        val result = service.getReadiness(query(NaraCollectionRunOperation.BASE_AMOUNT))

        assertThat(result.readyToComplete).isFalse()
        assertThat(result.targetSummary?.missingTargetCount).isEqualTo(1)
    }

    @Test
    @DisplayName("자동 기초금액 snapshot 결과가 모두 도착해도 원문 Job이 처리 중이면 완료 준비 상태가 아니다")
    fun getReadiness_automaticBaseAmountWithPendingPayload_returnsNotReady() {
        val service =
            service(
                noticeCount = 0,
                aggregate = aggregate(totalCount = 1, pendingCount = 1),
                targetSummary = outcomeSummary(selected = 2, sourcePayload = 1, externalFailure = 1),
            )

        val result = service.getReadiness(query(NaraCollectionRunOperation.BASE_AMOUNT))

        assertThat(result.readyToComplete).isFalse()
        assertThat(result.pendingPayloadCount).isEqualTo(1)
    }

    @Test
    @DisplayName("자동 기초금액 대상이 모두 외부 실패로 도착하면 원문 Job 0건이어도 완료 판단 가능하다")
    fun getReadiness_automaticBaseAmountAllExternalFailed_returnsReady() {
        val service =
            service(
                noticeCount = 0,
                aggregate = aggregate(),
                targetSummary = outcomeSummary(selected = 2, sourcePayload = 0, externalFailure = 2),
            )

        val result = service.getReadiness(query(NaraCollectionRunOperation.BASE_AMOUNT))

        assertThat(result.readyToComplete).isTrue()
        assertThat(result.targetSummary?.externalCallFailedTargetCount).isEqualTo(2)
        assertThat(result.sourcePayloadCount).isZero()
    }

    @ParameterizedTest
    @EnumSource(
        value = NaraSourcePayloadTerminalFixture::class,
        names = ["PROCESSED", "PARTIALLY_PROCESSED", "FAILED"],
    )
    @DisplayName("기초금액 Job은 성공, 부분 성공, 실패 모두 terminal이면 준비 조회상 완료 가능하다")
    fun getReadiness_baseAmountWithTerminalJob_returnsReady(fixture: NaraSourcePayloadTerminalFixture) {
        val service = service(noticeCount = 0, aggregate = fixture.aggregate)

        val result = service.getReadiness(query(NaraCollectionRunOperation.BASE_AMOUNT))

        assertThat(result.readyToComplete).isTrue()
        assertThat(result.failedPayloadCount).isEqualTo(if (fixture == NaraSourcePayloadTerminalFixture.FAILED) 1 else 0)
    }

    @Test
    @DisplayName("terminal Job의 item 처리 건수 등식이 깨졌다는 집계가 있으면 내부 오류로 거부한다")
    fun getReadiness_invalidTerminalItemCountInvariant_throwsInternalError() {
        val service =
            service(
                noticeCount = 0,
                aggregate =
                    aggregate(
                        totalCount = 1,
                        processedCount = 1,
                        terminalCount = 1,
                        itemCount = 2,
                        succeededItemCount = 1,
                        invalidTerminalItemCountJobCount = 1,
                    ),
            )

        assertInternalError { service.getReadiness(query(NaraCollectionRunOperation.BASE_AMOUNT)) }
    }

    @Test
    @DisplayName("수집 실행이나 등록 작업을 찾지 못하면 입력 오류로 거부하고 Job을 집계하지 않는다")
    fun getReadiness_missingContext_throwsInvalidInput() {
        var readinessCalled = false
        val service =
            service(
                context = { _, _ -> null },
                readiness = {
                    readinessCalled = true
                    aggregate()
                },
            )

        assertInvalidInput { service.getReadiness(query(NaraCollectionRunOperation.LICENSE_LIMIT)) }
        assertThat(readinessCalled).isFalse()
    }

    @ParameterizedTest
    @MethodSource("negativeAggregates")
    @DisplayName("집계값 중 하나라도 음수면 내부 오류로 거부한다")
    fun getReadiness_negativeAggregate_throwsInternalError(aggregate: NaraSourcePayloadJobReadinessResult) {
        val service = service(noticeCount = 1, aggregate = aggregate)

        assertInternalError { service.getReadiness(query(NaraCollectionRunOperation.BID_NOTICE_LIST)) }
    }

    @Test
    @DisplayName("대기 상태와 종료 상태 합계가 전체 Job 수와 다르면 내부 오류로 거부한다")
    fun getReadiness_inconsistentStatusAggregate_throwsInternalError() {
        val service =
            service(
                noticeCount = 1,
                aggregate = aggregate(totalCount = 2, pendingCount = 1, terminalCount = 0),
            )

        assertInternalError { service.getReadiness(query(NaraCollectionRunOperation.BID_NOTICE_LIST)) }
    }

    @Test
    @DisplayName("실패 item 수가 전체 item 수보다 크면 내부 오류로 거부한다")
    fun getReadiness_failedItemsExceedTotalItems_throwsInternalError() {
        val service =
            service(
                noticeCount = 1,
                aggregate =
                    aggregate(
                        totalCount = 1,
                        failedCount = 1,
                        terminalCount = 1,
                        itemCount = 1,
                        failedItemCount = 2,
                    ),
            )

        assertInternalError { service.getReadiness(query(NaraCollectionRunOperation.BID_NOTICE_LIST)) }
    }

    private fun service(
        noticeCount: Long,
        aggregate: NaraSourcePayloadJobReadinessResult,
        targetSummary: BidNoticeBaseAmountCollectionRunOutcomeSummary? = null,
        purchaseItemTargetSummary: PurchaseItemTargetSummary? = null,
    ): NaraCollectionRunService =
        service(
            context = { collectionRunId, operation -> context(collectionRunId, operation, noticeCount) },
            readiness = { aggregate },
            targetSummary = targetSummary,
            purchaseItemTargetSummary = purchaseItemTargetSummary,
        )

    private fun service(
        context: (Long, NaraCollectionRunOperation) -> NaraCollectionRunOperationReadinessContext?,
        readiness: (NaraSourcePayloadJobReadinessQuery) -> NaraSourcePayloadJobReadinessResult,
        targetSummary: BidNoticeBaseAmountCollectionRunOutcomeSummary? = null,
        purchaseItemTargetSummary: PurchaseItemTargetSummary? = null,
    ): NaraCollectionRunService =
        mock(BidNoticeBaseAmountCollectionRunTargetPort::class.java).let { runTargetPort ->
            `when`(runTargetPort.findOutcomeSummary(COLLECTION_RUN_ID)).thenReturn(targetSummary)
            val purchaseItemCollectionPort = mock(BidNoticePurchaseItemCollectionPort::class.java)
            purchaseItemTargetSummary?.let {
                `when`(purchaseItemCollectionPort.findSummary(COLLECTION_RUN_ID)).thenReturn(it)
            }
            NaraCollectionRunService(
                port = collectionRunPort,
                operationPublicationCoordinator = mock(),
                readinessContextPort = NaraCollectionRunOperationReadinessContextPort(context),
                runTargetPort = runTargetPort,
                purchaseItemCollectionPort = purchaseItemCollectionPort,
                sourcePayloadJobReadinessPort = NaraSourcePayloadJobReadinessPort(readiness),
                bidNoticeResultReadinessPort = mock(BidNoticeResultReadinessPort::class.java),
                bidNoticeResultStagePolicy = BidNoticeResultStagePolicy(),
                clock = Clock.systemUTC(),
                rangeLinks = mock(kr.co.mate.mate_api.application.port.out.bid.collectionrange.NaraRangeWriteLinkagePort::class.java),
                rangeFence = mock(kr.co.mate.mate_api.application.service.bid.collectionrange.NaraRangeWriteFenceService::class.java),
                coverageService =
                    mock(
                        kr.co.mate.mate_api.application.service.bid.collectioncoverage.NaraCollectionCoverageService::class.java,
                    ),
            )
        }

    private fun outcomeSummary(
        selected: Long,
        sourcePayload: Long,
        externalFailure: Long,
    ) = BidNoticeBaseAmountCollectionRunOutcomeSummary(selected, sourcePayload, externalFailure)

    private fun query(operation: NaraCollectionRunOperation) = NaraCollectionRunOperationReadinessQuery(COLLECTION_RUN_ID, operation)

    private fun context(
        collectionRunId: Long,
        operation: NaraCollectionRunOperation,
        noticeCount: Long,
    ) = NaraCollectionRunOperationReadinessContext(collectionRunId, operation, noticeCount)

    private fun assertInvalidInput(block: () -> Unit) {
        assertThatThrownBy(block)
            .isInstanceOfSatisfying(MateException::class.java) { exception ->
                assertThat(exception.errorCode).isEqualTo(GlobalErrorCode.INVALID_INPUT_VALUE)
            }
    }

    private fun assertInternalError(block: () -> Unit) {
        assertThatThrownBy(block)
            .isInstanceOfSatisfying(MateException::class.java) { exception ->
                assertThat(exception.errorCode).isEqualTo(GlobalErrorCode.INTERNAL_SERVER_ERROR)
            }
    }

    enum class NaraSourcePayloadTerminalFixture(
        val aggregate: NaraSourcePayloadJobReadinessResult,
    ) {
        PROCESSED(aggregate(totalCount = 1, processedCount = 1, terminalCount = 1)),
        PARTIALLY_PROCESSED(aggregate(totalCount = 1, partiallyProcessedCount = 1, terminalCount = 1)),
        FAILED(aggregate(totalCount = 1, failedCount = 1, terminalCount = 1)),
    }

    private companion object {
        private const val COLLECTION_RUN_ID = 101L

        @JvmStatic
        fun emptyEnrichmentContradictions(): Stream<Array<Any>> =
            Stream.of(
                arrayOf(
                    NaraCollectionRunOperation.LICENSE_LIMIT,
                    aggregate(totalCount = 1, pendingCount = 1),
                ),
                arrayOf(
                    NaraCollectionRunOperation.PARTICIPATION_REGION,
                    aggregate(totalCount = 1, processedCount = 1, terminalCount = 1),
                ),
                arrayOf(
                    NaraCollectionRunOperation.LICENSE_LIMIT,
                    aggregate(totalCount = 1, partiallyProcessedCount = 1, terminalCount = 1),
                ),
                arrayOf(
                    NaraCollectionRunOperation.PARTICIPATION_REGION,
                    aggregate(totalCount = 1, failedCount = 1, terminalCount = 1),
                ),
            )

        @JvmStatic
        fun negativeAggregates(): Stream<NaraSourcePayloadJobReadinessResult> =
            Stream.of(
                aggregate(totalCount = -1),
                aggregate(pendingCount = -1),
                aggregate(processedCount = -1),
                aggregate(partiallyProcessedCount = -1),
                aggregate(failedCount = -1),
                aggregate(terminalCount = -1),
                aggregate(itemCount = -1),
                aggregate(failedItemCount = -1),
            )

        fun aggregate(
            totalCount: Long = 0,
            pendingCount: Long = 0,
            processedCount: Long = 0,
            partiallyProcessedCount: Long = 0,
            failedCount: Long = 0,
            terminalCount: Long = 0,
            itemCount: Long = 0,
            succeededItemCount: Long = 0,
            failedItemCount: Long = 0,
            excludedItemCount: Long = 0,
            invalidTerminalItemCountJobCount: Long = 0,
        ) = NaraSourcePayloadJobReadinessResult(
            totalCount = totalCount,
            pendingCount = pendingCount,
            processedCount = processedCount,
            partiallyProcessedCount = partiallyProcessedCount,
            failedCount = failedCount,
            terminalCount = terminalCount,
            itemCount = itemCount,
            succeededItemCount = succeededItemCount,
            failedItemCount = failedItemCount,
            excludedItemCount = excludedItemCount,
            invalidTerminalItemCountJobCount = invalidTerminalItemCountJobCount,
        )
    }
}

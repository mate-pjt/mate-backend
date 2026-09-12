package kr.co.mate.mate_api.application.service.bid.baseamount.job

import kr.co.mate.mate_api.application.port.input.bid.baseamount.BidNoticeBaseAmountNormalizationUseCase
import kr.co.mate.mate_api.application.port.out.bid.baseamount.BidNoticeBaseAmountManualCollectionPort
import kr.co.mate.mate_api.application.port.out.bid.baseamount.command.BidNoticeBaseAmountManualCollectionCompleteCommand
import kr.co.mate.mate_api.application.port.out.bid.baseamount.command.BidNoticeBaseAmountNormalizeCommand
import kr.co.mate.mate_api.application.port.out.bid.baseamount.result.BidNoticeBaseAmountManualCollectionRecord
import kr.co.mate.mate_api.application.port.out.bid.baseamount.result.BidNoticeBaseAmountNormalizeResult
import kr.co.mate.mate_api.application.port.out.bid.collectionrun.NaraCollectionRunPort
import kr.co.mate.mate_api.application.port.out.bid.collectionrun.command.NaraCollectionRunOperationCompleteSaveCommand
import kr.co.mate.mate_api.application.port.out.bid.publication.BidNoticeUserPublicationEvidenceReadPort
import kr.co.mate.mate_api.application.port.out.bid.publication.BidNoticeUserPublicationProjectionPort
import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.NaraSourcePayloadProcessingJobPort
import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.command.NaraSourcePayloadJobCompleteCommand
import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.result.NaraSourcePayloadJobClaimResult
import kr.co.mate.mate_api.application.service.adminaudit.AdminAuditEventRecorder
import kr.co.mate.mate_api.application.service.bid.baseamount.BidNoticeBaseAmountBusinessTypePolicy
import kr.co.mate.mate_api.application.service.bid.baseamount.BidNoticeBaseAmountTechnicalFailureService
import kr.co.mate.mate_api.application.service.bid.collectionrun.NaraCollectionRunOperationPublicationCoordinator
import kr.co.mate.mate_api.application.service.nara.sourcepayloadjob.NaraSourcePayloadJobPermanentException
import kr.co.mate.mate_api.application.service.nara.sourcepayloadjob.NaraSourcePayloadJobTerminalFailureHandlerRegistry
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountCollectionTargetType
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountManualCollectionStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountRequestScope
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountSourceOperation
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountTargetObservation
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperation
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraSourcePayloadJobStatus
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraSourcePayloadType
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.mockito.Mockito.mock
import org.mockito.Mockito.never
import org.mockito.Mockito.verify
import org.mockito.Mockito.`when`
import java.lang.reflect.Proxy
import java.time.OffsetDateTime
import java.util.UUID

class BidNoticeBaseAmountSourcePayloadJobFinalizerTest {
    private val normalizationPort = mock(BidNoticeBaseAmountNormalizationUseCase::class.java)
    private val processingJobStub = RecordingProcessingJobPort()
    private val manualCollectionStub = RecordingManualCollectionPort()
    private val collectionRunStub = RecordingCollectionRunPort()
    private val terminalRegistry = mock(NaraSourcePayloadJobTerminalFailureHandlerRegistry::class.java)
    private val technicalFailureService = mock(BidNoticeBaseAmountTechnicalFailureService::class.java)
    private val finalizer =
        BidNoticeBaseAmountSourcePayloadJobFinalizer(
            normalizationUseCase = normalizationPort,
            manualCollectionPort = manualCollectionStub.port,
            operationPublicationCoordinator = collectionRunStub.coordinator,
            processingJobPort = processingJobStub.port,
            terminalFailureHandlerRegistry = terminalRegistry,
            technicalFailureService = technicalFailureService,
            businessTypePolicy = BidNoticeBaseAmountBusinessTypePolicy(),
            auditRecorder = mock(AdminAuditEventRecorder::class.java),
            writeGuard =
                kr.co.mate.mate_api.application.service.nara.sourcepayloadjob
                    .normalizationOnlyWriteGuard(),
        )

    @DisplayName("현재 token이 아닌 worker는 정규화와 Job 완료를 모두 수행하지 않는다")
    @Test
    fun finalize_staleToken_skipsAllWrites() {
        val claim = claim()
        val prepared = normalizePrepared()
        processingJobStub.claimForUpdate = null

        assertThat(finalizer.finalize(claim, prepared)).isFalse()

        verify(normalizationPort, never()).normalize(prepared.command)
        assertThat(processingJobStub.completedCommand).isNull()
    }

    @DisplayName("응답 전체 실패는 정규화 없이 모든 item을 실패로 Job에 기록한다")
    @Test
    fun finalize_batchFailure_completesFailedJobWithoutNormalize() {
        val claim = claim(itemCount = 3)
        val prepared =
            BidNoticeBaseAmountSourcePayloadPreparedResult.BatchFailure(
                businessType = BidType.CONSTRUCTION,
                itemCount = 3,
                errorMessage = "batch failure",
                processedAt = COMPLETED_AT,
            )
        processingJobStub.claimForUpdate = claim

        assertThat(finalizer.finalize(claim, prepared)).isTrue()

        val command = requireNotNull(processingJobStub.completedCommand)
        assertThat(command.status).isEqualTo(NaraSourcePayloadJobStatus.FAILED)
        assertThat(command.itemCount).isEqualTo(3)
        assertThat(command.succeededItemCount).isZero()
        assertThat(command.failedItemCount).isEqualTo(3)
        assertThat(command.excludedItemCount).isZero()
        assertThat(command.errorMessage).isEqualTo("batch failure")
        verify(terminalRegistry)
            .handleIfPresent(
                kr.co.mate.mate_api.application.service.nara.sourcepayloadjob.NaraSourcePayloadJobTerminalFailureContext(
                    jobId = claim.jobId,
                    payloadType = claim.payloadType,
                    requestKey = claim.requestKey,
                    collectionRunId = claim.collectionRunId,
                    collectionOperation = claim.collectionOperation,
                    errorCode = "BASE_AMOUNT_BATCH_FAILURE",
                    errorMessage = "batch failure",
                    failedAt = COMPLETED_AT,
                ),
            )
        verify(normalizationPort, never()).normalize(normalizePrepared().command)
    }

    @DisplayName("단건 대상 전체 실패는 terminal handler를 한 번 호출한 뒤 Job을 FAILED로 완료한다")
    @Test
    fun finalize_targetFailure_callsTerminalHandlerExactlyOnce() {
        val claim = claim(itemCount = 1)
        val prepared =
            normalizePrepared(itemCount = 1).let {
                BidNoticeBaseAmountSourcePayloadPreparedResult.Normalize(
                    businessType = BidType.CONSTRUCTION,
                    command =
                        it.command.copy(
                            requestScope = BidNoticeBaseAmountRequestScope.BID_NOTICE,
                            targetBidNoticeId = 21L,
                            requestedBidNtceNo = "R26BK000001",
                            requestedBidNtceOrd = "000",
                        ),
                )
            }
        processingJobStub.claimForUpdate = claim
        `when`(normalizationPort.normalize(prepared.command))
            .thenReturn(
                BidNoticeBaseAmountNormalizeResult(
                    sourcePayloadId = 12L,
                    itemCount = 1,
                    succeededItemCount = 0,
                    failedItemCount = 1,
                    excludedItemCount = 0,
                    targetObservation = BidNoticeBaseAmountTargetObservation.FAILURE,
                ),
            )

        assertThat(finalizer.finalize(claim, prepared)).isTrue()

        verify(terminalRegistry)
            .handleIfPresent(
                kr.co.mate.mate_api.application.service.nara.sourcepayloadjob.NaraSourcePayloadJobTerminalFailureContext(
                    jobId = claim.jobId,
                    payloadType = claim.payloadType,
                    requestKey = claim.requestKey,
                    collectionRunId = claim.collectionRunId,
                    collectionOperation = claim.collectionOperation,
                    errorCode = "BASE_AMOUNT_TARGET_FAILURE",
                    errorMessage = "단건 재확인 대상 공고를 정상 처리하지 못했습니다. failedItemCount=1",
                    failedAt = COMPLETED_AT,
                ),
            )
        assertThat(processingJobStub.completedCommand?.status).isEqualTo(NaraSourcePayloadJobStatus.FAILED)
    }

    @DisplayName("정규화 결과는 성공, 전체 실패, 부분 실패 상태로 정확히 분기한다")
    @Test
    fun finalize_normalizeResult_mapsEveryTerminalStatus() {
        val cases =
            listOf(
                BidNoticeBaseAmountNormalizeResult(12L, 2, 2, 0, 0) to NaraSourcePayloadJobStatus.PROCESSED,
                BidNoticeBaseAmountNormalizeResult(12L, 2, 0, 2, 0) to NaraSourcePayloadJobStatus.FAILED,
                BidNoticeBaseAmountNormalizeResult(12L, 3, 1, 1, 1) to NaraSourcePayloadJobStatus.PARTIALLY_PROCESSED,
                BidNoticeBaseAmountNormalizeResult(12L, 0, 0, 0, 0) to NaraSourcePayloadJobStatus.PROCESSED,
            )

        cases.forEach { (normalized, expectedStatus) ->
            val localNormalizationPort = mock(BidNoticeBaseAmountNormalizationUseCase::class.java)
            val localJobStub = RecordingProcessingJobPort()
            val localFinalizer =
                BidNoticeBaseAmountSourcePayloadJobFinalizer(
                    normalizationUseCase = localNormalizationPort,
                    manualCollectionPort = manualCollectionStub.port,
                    operationPublicationCoordinator = collectionRunStub.coordinator,
                    processingJobPort = localJobStub.port,
                    terminalFailureHandlerRegistry = terminalRegistry,
                    technicalFailureService = technicalFailureService,
                    businessTypePolicy = BidNoticeBaseAmountBusinessTypePolicy(),
                    auditRecorder = mock(AdminAuditEventRecorder::class.java),
                    writeGuard =
                        kr.co.mate.mate_api.application.service.nara.sourcepayloadjob
                            .normalizationOnlyWriteGuard(),
                )
            val claim = claim(itemCount = normalized.itemCount)
            val prepared = normalizePrepared(itemCount = normalized.itemCount)
            localJobStub.claimForUpdate = claim
            `when`(localNormalizationPort.normalize(prepared.command)).thenReturn(normalized)

            assertThat(localFinalizer.finalize(claim, prepared)).isTrue()

            assertThat(localJobStub.completedCommand?.status).isEqualTo(expectedStatus)
            assertThat(localJobStub.completedCommand?.completedAt).isEqualTo(COMPLETED_AT)
        }
    }

    @DisplayName("수동 정상 데이터는 Job, 수동 요청과 Collection Run을 같은 finalizer에서 완료한다")
    @Test
    fun finalize_manualSuccess_completesManualRequestAndCollectionRun() {
        val claim = claim(itemCount = 1)
        val prepared =
            normalizePrepared(itemCount = 1).let {
                BidNoticeBaseAmountSourcePayloadPreparedResult.Normalize(
                    businessType = BidType.CONSTRUCTION,
                    command =
                        it.command.copy(
                            requestScope = BidNoticeBaseAmountRequestScope.BID_NOTICE,
                            targetBidNoticeId = 21L,
                            requestedBidNtceNo = "R26BK000001",
                            requestedBidNtceOrd = "000",
                        ),
                )
            }
        val manual =
            BidNoticeBaseAmountManualCollectionRecord(
                requestId = 91L,
                manualExecutionId = UUID.fromString("d3719ba2-d589-48ce-9384-019d58a627eb"),
                idempotencyKey = "manual-finalizer",
                bidNoticeId = 21L,
                bidNtceNo = "R26BK000001",
                bidNtceOrd = "000",
                targetType = BidNoticeBaseAmountCollectionTargetType.BASE_AMOUNT,
                businessType = BidType.CONSTRUCTION,
                status = BidNoticeBaseAmountManualCollectionStatus.PROCESSING,
                collectionRunId = 700L,
                requestKey = "base-amount:window:202607251020:1",
                processingJobId = 11L,
                processingToken = UUID.randomUUID(),
                processingStartedAt = COMPLETED_AT.minusMinutes(1),
                createdAt = COMPLETED_AT.minusMinutes(2),
                requestedByPrincipal = "test-operator",
                requestedByOperatorId = null,
                completedAt = null,
            )
        processingJobStub.claimForUpdate = claim
        manualCollectionStub.foundRecord = manual
        `when`(normalizationPort.normalize(prepared.command))
            .thenReturn(
                BidNoticeBaseAmountNormalizeResult(
                    sourcePayloadId = 12L,
                    itemCount = 1,
                    succeededItemCount = 1,
                    failedItemCount = 0,
                    excludedItemCount = 0,
                    targetObservation = BidNoticeBaseAmountTargetObservation.SUCCESS,
                ),
            )

        assertThat(finalizer.finalize(claim, prepared)).isTrue()

        assertThat(manualCollectionStub.completedCommand?.status)
            .isEqualTo(BidNoticeBaseAmountManualCollectionStatus.SUCCEEDED)
        assertThat(manualCollectionStub.completedCommand?.processingJobId).isEqualTo(11L)
        assertThat(collectionRunStub.completedCommand?.collectionRunId).isEqualTo(700L)
        assertThat(collectionRunStub.completedCommand?.operation).isEqualTo(NaraCollectionRunOperation.BASE_AMOUNT)
    }

    @DisplayName("정규화 처리 건수 등식이 깨지면 Job을 완료하지 않고 영구 실패한다")
    @Test
    fun finalize_invalidItemCountInvariant_rejectsBeforeJobCompletion() {
        val claim = claim(itemCount = 3)
        val prepared = normalizePrepared(itemCount = 3)
        processingJobStub.claimForUpdate = claim
        `when`(normalizationPort.normalize(prepared.command))
            .thenReturn(BidNoticeBaseAmountNormalizeResult(12L, 3, 1, 1, 0))

        assertThatThrownBy { finalizer.finalize(claim, prepared) }
            .isInstanceOf(NaraSourcePayloadJobPermanentException::class.java)

        assertThat(processingJobStub.completedCommand).isNull()
    }

    @DisplayName("잠근 Job의 완료 저장이 실패하면 성공으로 반환하지 않는다")
    @Test
    fun finalize_jobCompletionRejected_throwsInsteadOfReturningSuccess() {
        val claim = claim()
        val prepared = normalizePrepared()
        processingJobStub.claimForUpdate = claim
        `when`(normalizationPort.normalize(prepared.command))
            .thenReturn(BidNoticeBaseAmountNormalizeResult(12L, 0, 0, 0, 0))
        processingJobStub.completeResult = false

        assertThatThrownBy { finalizer.finalize(claim, prepared) }
            .isInstanceOf(IllegalStateException::class.java)
    }

    private fun normalizePrepared(itemCount: Int = 0): BidNoticeBaseAmountSourcePayloadPreparedResult.Normalize =
        BidNoticeBaseAmountSourcePayloadPreparedResult.Normalize(
            businessType = BidType.CONSTRUCTION,
            command =
                BidNoticeBaseAmountNormalizeCommand(
                    sourcePayloadId = 12L,
                    sourceOperation = BidNoticeBaseAmountSourceOperation.BASE_AMOUNT,
                    businessType = BidType.CONSTRUCTION,
                    requestScope = BidNoticeBaseAmountRequestScope.WINDOW,
                    targetBidNoticeId = null,
                    requestedBidNtceNo = null,
                    requestedBidNtceOrd = null,
                    itemCount = itemCount,
                    excludedItemCount = 0,
                    items = emptyList(),
                    valueCandidates = emptyList(),
                    completeSnapshot = null,
                    failures = emptyList(),
                    candidates = emptyList(),
                    sourcePayloadFetchedAt = COMPLETED_AT.minusMinutes(1),
                    checkedAt = COMPLETED_AT.minusMinutes(1),
                    normalizedAt = COMPLETED_AT,
                ),
        )

    private fun claim(itemCount: Int = 0): NaraSourcePayloadJobClaimResult =
        NaraSourcePayloadJobClaimResult(
            jobId = 11L,
            payloadType = NaraSourcePayloadType.BASE_AMOUNT,
            requestKey = "base-amount:window:202607251020:1",
            processingToken = UUID.fromString("eb655ee9-08ab-4c08-b9ee-612c4a2dcbb7"),
            status = NaraSourcePayloadJobStatus.PROCESSING,
            processingAttemptCount = 1,
            processingStartedAt = COMPLETED_AT.minusSeconds(1),
            itemCount = itemCount,
            collectionRunId = 700L,
            collectionOperation = NaraCollectionRunOperation.BASE_AMOUNT,
            businessType = BidType.CONSTRUCTION,
            pageNo = 1,
        )

    private class RecordingProcessingJobPort {
        var claimForUpdate: NaraSourcePayloadJobClaimResult? = null
        var completeResult: Boolean = true
        var completedCommand: NaraSourcePayloadJobCompleteCommand? = null

        val port: NaraSourcePayloadProcessingJobPort =
            Proxy.newProxyInstance(
                NaraSourcePayloadProcessingJobPort::class.java.classLoader,
                arrayOf(NaraSourcePayloadProcessingJobPort::class.java),
            ) { _, method, args ->
                when (method.name) {
                    "findClaimForUpdate" -> claimForUpdate
                    "complete" -> {
                        completedCommand = args.single() as NaraSourcePayloadJobCompleteCommand
                        completeResult
                    }

                    else -> error("이 테스트에서 호출하지 않는 공통 Job 포트 메서드입니다. method=${method.name}")
                }
            } as NaraSourcePayloadProcessingJobPort
    }

    private class RecordingManualCollectionPort {
        var foundRecord: BidNoticeBaseAmountManualCollectionRecord? = null
        var completedCommand: BidNoticeBaseAmountManualCollectionCompleteCommand? = null

        val port: BidNoticeBaseAmountManualCollectionPort =
            Proxy.newProxyInstance(
                BidNoticeBaseAmountManualCollectionPort::class.java.classLoader,
                arrayOf(BidNoticeBaseAmountManualCollectionPort::class.java),
            ) { _, method, args ->
                when (method.name) {
                    "findByProcessingJobIdForUpdate" -> foundRecord
                    "complete" -> {
                        completedCommand = args.single() as BidNoticeBaseAmountManualCollectionCompleteCommand
                        true
                    }

                    else -> error("이 테스트에서 호출하지 않는 수동 요청 포트 메서드입니다. method=${method.name}")
                }
            } as BidNoticeBaseAmountManualCollectionPort
    }

    private class RecordingCollectionRunPort {
        var completedCommand: NaraCollectionRunOperationCompleteSaveCommand? = null

        val port: NaraCollectionRunPort =
            Proxy.newProxyInstance(
                NaraCollectionRunPort::class.java.classLoader,
                arrayOf(NaraCollectionRunPort::class.java),
            ) { _, method, args ->
                when (method.name) {
                    "completeOperation" -> {
                        completedCommand = args.single() as NaraCollectionRunOperationCompleteSaveCommand
                        null
                    }

                    else -> error("이 테스트에서 호출하지 않는 Collection Run 포트 메서드입니다. method=${method.name}")
                }
            } as NaraCollectionRunPort

        val coordinator =
            NaraCollectionRunOperationPublicationCoordinator(
                port,
                BidNoticeUserPublicationEvidenceReadPort { _, _ -> emptyList() },
                BidNoticeUserPublicationProjectionPort { emptySet() },
                mock(kr.co.mate.mate_api.application.service.bid.noticeevent.BidNoticeAlertEventDispatchService::class.java),
            )
    }

    private companion object {
        private val COMPLETED_AT = OffsetDateTime.parse("2026-07-25T10:30:00+09:00")
    }
}

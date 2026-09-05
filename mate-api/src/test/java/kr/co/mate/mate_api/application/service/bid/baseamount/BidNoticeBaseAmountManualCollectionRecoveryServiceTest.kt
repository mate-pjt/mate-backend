package kr.co.mate.mate_api.application.service.bid.baseamount

import kr.co.mate.mate_api.application.port.out.bid.baseamount.BidNoticeBaseAmountManualCollectionPort
import kr.co.mate.mate_api.application.port.out.bid.baseamount.command.BidNoticeBaseAmountManualCollectionCompleteCommand
import kr.co.mate.mate_api.application.port.out.bid.baseamount.command.BidNoticeBaseAmountManualCollectionFailCommand
import kr.co.mate.mate_api.application.port.out.bid.baseamount.result.BidNoticeBaseAmountManualCollectionRecord
import kr.co.mate.mate_api.application.port.out.bid.baseamount.result.BidNoticeBaseAmountManualCollectionStaleRecord
import kr.co.mate.mate_api.application.port.out.bid.collectionrun.NaraCollectionRunOperationAcceptancePort
import kr.co.mate.mate_api.application.port.out.bid.collectionrun.NaraCollectionRunPort
import kr.co.mate.mate_api.application.port.out.bid.collectionrun.command.NaraCollectionRunOperationCompleteSaveCommand
import kr.co.mate.mate_api.application.port.out.bid.collectionrun.command.NaraCollectionRunOperationFailureSaveCommand
import kr.co.mate.mate_api.application.port.out.bid.collectionrun.result.NaraCollectionRunOperationCompleteSaveResult
import kr.co.mate.mate_api.application.port.out.bid.collectionrun.result.NaraCollectionRunOperationFailureSaveResult
import kr.co.mate.mate_api.application.port.out.bid.publication.BidNoticeUserPublicationEvidenceReadPort
import kr.co.mate.mate_api.application.port.out.bid.publication.BidNoticeUserPublicationProjectionPort
import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.NaraSourcePayloadProcessingJobPort
import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.result.NaraSourcePayloadJobStateResult
import kr.co.mate.mate_api.application.service.adminaudit.AdminAuditEventRecorder
import kr.co.mate.mate_api.application.service.bid.collectionrun.NaraCollectionRunOperationPublicationCoordinator
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountCollectionTargetType
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountManualCollectionStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperation
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperationStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunStatus
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraSourcePayloadJobStatus
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.mockito.Mockito.mock
import java.lang.reflect.Proxy
import java.time.Clock
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.UUID

class BidNoticeBaseAmountManualCollectionRecoveryServiceTest {
    @DisplayName("현재 시각에서 정확히 30분 지난 PROCESSING 요청부터 최대 100건을 조회한다")
    @Test
    fun recover_atStaleBoundary_queriesInclusiveThirtyMinuteCutoff() {
        val fixture = Fixture()
        val service = BidNoticeBaseAmountManualCollectionRecoveryService(fixture.manual.port, fixture.transaction, CLOCK)

        val recovered = service.recover()

        assertThat(recovered).isZero()
        assertThat(fixture.manual.staleStartedBefore).isEqualTo(NOW.minusMinutes(30))
        assertThat(fixture.manual.staleLimit).isEqualTo(100)
    }

    @DisplayName("Job이 없는 stale 요청은 현재 token과 PENDING operation이 모두 일치할 때만 PENDING으로 복구한다")
    @Test
    fun recover_withoutJobAndCurrentToken_returnsRequestToPending() {
        val fixture = Fixture()
        val candidate = candidate(processingJobId = null)
        fixture.manual.locked = manualRecord(processingJobId = null)

        fixture.transaction.recover(candidate)

        assertThat(fixture.manual.recoveredRequestId).isEqualTo(REQUEST_ID)
        assertThat(fixture.manual.recoveredToken).isEqualTo(PROCESSING_TOKEN)
        assertThat(fixture.manual.recoveredAt).isEqualTo(NOW)
        assertThat(fixture.collectionRun.completedCommand).isNull()
        assertThat(fixture.collectionRun.failedCommand).isNull()
    }

    @DisplayName("Job이 없는 stale 요청의 token이 이미 바뀌었으면 오래된 worker는 상태를 변경하지 않는다")
    @Test
    fun recover_withoutJobAndStaleToken_skipsEveryWrite() {
        val fixture = Fixture()
        fixture.manual.locked = manualRecord(processingJobId = null).copy(processingToken = UUID.randomUUID())

        fixture.transaction.recover(candidate(processingJobId = null))

        assertThat(fixture.manual.recoveredRequestId).isNull()
        assertThat(fixture.collectionRun.completedCommand).isNull()
        assertThat(fixture.collectionRun.failedCommand).isNull()
    }

    @DisplayName("연결 Job이 RECEIVED, PROCESSING 또는 RETRY_WAIT이면 공통 Job 복구에 맡기고 수동 상태를 유지한다")
    @Test
    fun recover_withNonTerminalJob_keepsManualProcessing() {
        listOf(
            NaraSourcePayloadJobStatus.RECEIVED,
            NaraSourcePayloadJobStatus.PROCESSING,
            NaraSourcePayloadJobStatus.RETRY_WAIT,
        ).forEach { status ->
            val fixture = Fixture()
            fixture.processingJob.state = job(status = status)
            fixture.manual.lockedByJob = manualRecord()

            fixture.transaction.recover(candidate())

            assertThat(fixture.manual.completedCommand).describedAs(status.name).isNull()
            assertThat(fixture.manual.failedCommand).describedAs(status.name).isNull()
            assertThat(fixture.collectionRun.completedCommand).describedAs(status.name).isNull()
            assertThat(fixture.collectionRun.failedCommand).describedAs(status.name).isNull()
        }
    }

    @DisplayName("성공 데이터와 정상 0건 terminal Job은 각각 SUCCEEDED와 NO_DATA로 정합화한다")
    @Test
    fun recover_withSuccessfulTerminalJob_mapsManualCompletionStatus() {
        val cases =
            listOf(
                job(
                    status = NaraSourcePayloadJobStatus.PROCESSED,
                    itemCount = 1,
                    succeededItemCount = 1,
                ) to BidNoticeBaseAmountManualCollectionStatus.SUCCEEDED,
                job(
                    status = NaraSourcePayloadJobStatus.PROCESSED,
                    itemCount = 1,
                    excludedItemCount = 1,
                ) to BidNoticeBaseAmountManualCollectionStatus.NO_DATA,
            )

        cases.forEach { (job, expectedStatus) ->
            val fixture = Fixture()
            fixture.processingJob.state = job
            fixture.manual.lockedByJob = manualRecord()

            fixture.transaction.recover(candidate())

            assertThat(fixture.manual.completedCommand?.status).isEqualTo(expectedStatus)
            assertThat(fixture.manual.completedCommand?.processingJobId).isEqualTo(JOB_ID)
            assertThat(fixture.collectionRun.completedCommand?.collectionRunId).isEqualTo(COLLECTION_RUN_ID)
            assertThat(fixture.collectionRun.failedCommand).isNull()
        }
    }

    @DisplayName("FAILED Job은 수동 요청과 Collection Run에 실패를 기록하고 빈 오류 메시지는 안전한 기본값으로 대체한다")
    @Test
    fun recover_withFailedJob_failsManualRequestAndRun() {
        val fixture = Fixture()
        fixture.processingJob.state = job(status = NaraSourcePayloadJobStatus.FAILED, errorMessage = " ")
        fixture.manual.lockedByJob = manualRecord()

        fixture.transaction.recover(candidate())

        assertThat(fixture.manual.failedCommand?.errorCode).isEqualTo("MANUAL_STALE_JOB_FAILED")
        assertThat(fixture.manual.failedCommand?.errorMessage)
            .isEqualTo("수동 수집 원문 처리 Job이 최종 실패했습니다.")
        assertThat(fixture.collectionRun.failedCommand?.errorCode).isEqualTo("MANUAL_STALE_JOB_FAILED")
        assertThat(fixture.collectionRun.completedCommand).isNull()
    }

    @DisplayName("terminal Job 처리 건수 등식이 깨지면 C006이며 수동 요청과 Run을 변경하지 않는다")
    @Test
    fun recover_terminalJobWithInvalidCounts_rejectsBeforeWrite() {
        val fixture = Fixture()
        fixture.processingJob.state =
            job(
                status = NaraSourcePayloadJobStatus.PROCESSED,
                itemCount = 2,
                succeededItemCount = 1,
            )
        fixture.manual.lockedByJob = manualRecord()

        val exception = assertThrows<MateException> { fixture.transaction.recover(candidate()) }

        assertThat(exception.errorCode).isEqualTo(GlobalErrorCode.INTERNAL_SERVER_ERROR)
        assertThat(fixture.manual.completedCommand).isNull()
        assertThat(fixture.manual.failedCommand).isNull()
        assertThat(fixture.collectionRun.completedCommand).isNull()
        assertThat(fixture.collectionRun.failedCommand).isNull()
    }

    @DisplayName("stale 요청과 Job의 Run 또는 operation 연결이 다르면 C006이며 상태를 변경하지 않는다")
    @Test
    fun recover_jobIdentityMismatch_rejectsBeforeWrite() {
        val mismatches =
            listOf(
                job(status = NaraSourcePayloadJobStatus.PROCESSED).copy(collectionRunId = COLLECTION_RUN_ID + 1),
                job(status = NaraSourcePayloadJobStatus.PROCESSED)
                    .copy(collectionOperation = NaraCollectionRunOperation.BID_NOTICE_LIST),
            )

        mismatches.forEach { mismatched ->
            val fixture = Fixture()
            fixture.processingJob.state = mismatched
            fixture.manual.lockedByJob = manualRecord()

            val exception = assertThrows<MateException> { fixture.transaction.recover(candidate()) }

            assertThat(exception.errorCode).isEqualTo(GlobalErrorCode.INTERNAL_SERVER_ERROR)
            assertThat(fixture.manual.completedCommand).isNull()
            assertThat(fixture.manual.failedCommand).isNull()
        }
    }

    private class Fixture {
        val manual = RecordingManualPort()
        val processingJob = RecordingProcessingJobPort()
        val collectionRun = RecordingCollectionRunPort()
        val transaction =
            BidNoticeBaseAmountManualCollectionRecoveryTransaction(
                manualCollectionPort = manual.port,
                processingJobPort = processingJob.port,
                operationAcceptancePort =
                    NaraCollectionRunOperationAcceptancePort { _, _ ->
                        NaraCollectionRunOperationStatus.PENDING
                    },
                operationPublicationCoordinator = collectionRun.coordinator,
                auditRecorder = mock(AdminAuditEventRecorder::class.java),
                clock = CLOCK,
            )
    }

    private class RecordingManualPort {
        var staleStartedBefore: OffsetDateTime? = null
        var staleLimit: Int? = null
        var locked: BidNoticeBaseAmountManualCollectionRecord? = null
        var lockedByJob: BidNoticeBaseAmountManualCollectionRecord? = null
        var recoveredRequestId: Long? = null
        var recoveredToken: UUID? = null
        var recoveredAt: OffsetDateTime? = null
        var completedCommand: BidNoticeBaseAmountManualCollectionCompleteCommand? = null
        var failedCommand: BidNoticeBaseAmountManualCollectionFailCommand? = null

        val port: BidNoticeBaseAmountManualCollectionPort =
            Proxy.newProxyInstance(
                BidNoticeBaseAmountManualCollectionPort::class.java.classLoader,
                arrayOf(BidNoticeBaseAmountManualCollectionPort::class.java),
            ) { _, method, args ->
                when (method.name) {
                    "findStaleProcessing" -> {
                        staleStartedBefore = args[0] as OffsetDateTime
                        staleLimit = args[1] as Int
                        emptyList<BidNoticeBaseAmountManualCollectionStaleRecord>()
                    }

                    "findByIdForUpdate" -> locked
                    "findByProcessingJobIdForUpdate" -> lockedByJob
                    "recoverPending" -> {
                        recoveredRequestId = args[0] as Long
                        recoveredToken = args[1] as UUID
                        recoveredAt = args[2] as OffsetDateTime
                        true
                    }

                    "complete" -> {
                        completedCommand = args.single() as BidNoticeBaseAmountManualCollectionCompleteCommand
                        true
                    }

                    "fail" -> {
                        failedCommand = args.single() as BidNoticeBaseAmountManualCollectionFailCommand
                        true
                    }

                    else -> error("이 테스트에서 호출하지 않는 수동 요청 포트 메서드입니다. method=${method.name}")
                }
            } as BidNoticeBaseAmountManualCollectionPort
    }

    private class RecordingProcessingJobPort {
        var state: NaraSourcePayloadJobStateResult? = null
        val port: NaraSourcePayloadProcessingJobPort =
            Proxy.newProxyInstance(
                NaraSourcePayloadProcessingJobPort::class.java.classLoader,
                arrayOf(NaraSourcePayloadProcessingJobPort::class.java),
            ) { _, method, _ ->
                when (method.name) {
                    "findStateForUpdate" -> state
                    else -> error("이 테스트에서 호출하지 않는 Job 포트 메서드입니다. method=${method.name}")
                }
            } as NaraSourcePayloadProcessingJobPort
    }

    private class RecordingCollectionRunPort {
        var completedCommand: NaraCollectionRunOperationCompleteSaveCommand? = null
        var failedCommand: NaraCollectionRunOperationFailureSaveCommand? = null
        val port: NaraCollectionRunPort =
            Proxy.newProxyInstance(
                NaraCollectionRunPort::class.java.classLoader,
                arrayOf(NaraCollectionRunPort::class.java),
            ) { _, method, args ->
                when (method.name) {
                    "completeOperation" -> {
                        completedCommand = args.single() as NaraCollectionRunOperationCompleteSaveCommand
                        NaraCollectionRunOperationCompleteSaveResult(
                            collectionRunId = completedCommand?.collectionRunId ?: error("Run ID가 없습니다."),
                            runStatus = NaraCollectionRunStatus.COMPLETED,
                            operation = NaraCollectionRunOperation.BASE_AMOUNT,
                            operationStatus = NaraCollectionRunOperationStatus.COMPLETED,
                            totalNoticeCount = 0,
                            hasRowsCount = 0,
                            noRowsCount = 0,
                            failedCount = 0,
                            duplicate = false,
                        )
                    }

                    "failOperation" -> {
                        failedCommand = args.single() as NaraCollectionRunOperationFailureSaveCommand
                        NaraCollectionRunOperationFailureSaveResult(
                            collectionRunId = failedCommand?.collectionRunId ?: error("Run ID가 없습니다."),
                            runStatus = NaraCollectionRunStatus.FAILED,
                            operation = NaraCollectionRunOperation.BASE_AMOUNT,
                            operationStatus = NaraCollectionRunOperationStatus.FAILED,
                            skippedOperations = emptyList(),
                            abortedOperations = emptyList(),
                            duplicate = false,
                        )
                    }

                    else -> error("이 테스트에서 호출하지 않는 Run 포트 메서드입니다. method=${method.name}")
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
        private val NOW = OffsetDateTime.parse("2026-07-29T06:00:00Z")
        private val CLOCK = Clock.fixed(Instant.parse("2026-07-29T06:00:00Z"), ZoneOffset.UTC)
        private const val REQUEST_ID = 91L
        private const val JOB_ID = 81L
        private const val COLLECTION_RUN_ID = 71L
        private const val BID_NOTICE_ID = 61L
        private val PROCESSING_TOKEN = UUID.fromString("fa4054cf-4f21-43f0-a697-8a1ef02a1b40")

        private fun candidate(processingJobId: Long? = JOB_ID) =
            BidNoticeBaseAmountManualCollectionStaleRecord(
                requestId = REQUEST_ID,
                processingJobId = processingJobId,
                processingToken = PROCESSING_TOKEN,
            )

        private fun manualRecord(processingJobId: Long? = JOB_ID) =
            BidNoticeBaseAmountManualCollectionRecord(
                requestId = REQUEST_ID,
                manualExecutionId = UUID.fromString("2eb642e7-812c-4019-8330-b45a0d48271a"),
                idempotencyKey = "operator-request-1",
                bidNoticeId = BID_NOTICE_ID,
                bidNtceNo = "R26BK000001",
                bidNtceOrd = "000",
                targetType = BidNoticeBaseAmountCollectionTargetType.BASE_AMOUNT,
                businessType = BidType.CONSTRUCTION,
                status = BidNoticeBaseAmountManualCollectionStatus.PROCESSING,
                collectionRunId = COLLECTION_RUN_ID,
                requestKey = "BASE_AMOUNT_MANUAL:71:BASE_AMOUNT:61",
                processingJobId = processingJobId,
                processingToken = PROCESSING_TOKEN,
                processingStartedAt = NOW.minusMinutes(31),
                createdAt = NOW.minusHours(1),
                requestedByPrincipal = "test-operator",
                requestedByOperatorId = null,
                completedAt = null,
            )

        private fun job(
            status: NaraSourcePayloadJobStatus,
            itemCount: Int = 0,
            succeededItemCount: Int = 0,
            failedItemCount: Int = 0,
            excludedItemCount: Int = 0,
            errorMessage: String? = null,
        ) = NaraSourcePayloadJobStateResult(
            jobId = JOB_ID,
            status = status,
            collectionRunId = COLLECTION_RUN_ID,
            collectionOperation = NaraCollectionRunOperation.BASE_AMOUNT,
            itemCount = itemCount,
            succeededItemCount = succeededItemCount,
            failedItemCount = failedItemCount,
            excludedItemCount = excludedItemCount,
            errorMessage = errorMessage,
        )
    }
}

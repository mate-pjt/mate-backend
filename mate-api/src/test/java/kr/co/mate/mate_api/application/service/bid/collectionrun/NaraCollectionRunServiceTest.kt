package kr.co.mate.mate_api.application.service.bid.collectionrun

import kr.co.mate.mate_api.application.port.input.bid.collectionrun.NaraCollectionRunCreateCommand
import kr.co.mate.mate_api.application.port.input.bid.collectionrun.NaraCollectionRunOperationCompleteCommand
import kr.co.mate.mate_api.application.port.input.bid.collectionrun.NaraCollectionRunOperationFailureCommand
import kr.co.mate.mate_api.application.port.out.bid.baseamount.BidNoticeBaseAmountCollectionRunTargetPort
import kr.co.mate.mate_api.application.port.out.bid.bidresult.BidNoticeResultReadinessPort
import kr.co.mate.mate_api.application.port.out.bid.collectionrun.NaraCollectionRunOperationReadinessContextPort
import kr.co.mate.mate_api.application.port.out.bid.collectionrun.NaraCollectionRunPort
import kr.co.mate.mate_api.application.port.out.bid.collectionrun.command.NaraCollectionRunOperationCompleteSaveCommand
import kr.co.mate.mate_api.application.port.out.bid.collectionrun.command.NaraCollectionRunOperationFailureSaveCommand
import kr.co.mate.mate_api.application.port.out.bid.collectionrun.command.NaraCollectionRunSaveCommand
import kr.co.mate.mate_api.application.port.out.bid.collectionrun.result.NaraCollectionRunOperationCompleteSaveResult
import kr.co.mate.mate_api.application.port.out.bid.collectionrun.result.NaraCollectionRunOperationFailureSaveResult
import kr.co.mate.mate_api.application.port.out.bid.collectionrun.result.NaraCollectionRunOperationSaveResult
import kr.co.mate.mate_api.application.port.out.bid.collectionrun.result.NaraCollectionRunSaveResult
import kr.co.mate.mate_api.application.port.out.bid.purchaseitem.BidNoticePurchaseItemCollectionPort
import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.NaraSourcePayloadJobReadinessPort
import kr.co.mate.mate_api.application.service.bid.bidresult.BidNoticeResultStagePolicy
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionMode
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperation
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperationStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunStatus
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.mockito.ArgumentMatchers.any
import org.mockito.Mockito.doAnswer
import org.mockito.Mockito.mock
import org.mockito.Mockito.verifyNoInteractions
import java.time.Clock
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneId

class NaraCollectionRunServiceTest {
    private val rangeLinks = mock(kr.co.mate.mate_api.application.port.out.bid.collectionrange.NaraRangeWriteLinkagePort::class.java)
    private val port: NaraCollectionRunPort = mock()
    private val operationPublicationCoordinator: NaraCollectionRunOperationPublicationCoordinator = mock()
    private val readinessContextPort: NaraCollectionRunOperationReadinessContextPort = mock()
    private val runTargetPort: BidNoticeBaseAmountCollectionRunTargetPort = mock()
    private val purchaseItemCollectionPort: BidNoticePurchaseItemCollectionPort = mock()
    private val sourcePayloadJobReadinessPort: NaraSourcePayloadJobReadinessPort = mock()
    private val bidNoticeResultReadinessPort: BidNoticeResultReadinessPort = mock()
    private val bidNoticeResultStagePolicy = BidNoticeResultStagePolicy()
    private val clock: Clock = Clock.fixed(Instant.parse("2026-07-07T01:00:00Z"), ZoneId.of("Asia/Seoul"))
    private val service =
        NaraCollectionRunService(
            port,
            operationPublicationCoordinator,
            readinessContextPort,
            runTargetPort,
            purchaseItemCollectionPort,
            sourcePayloadJobReadinessPort,
            bidNoticeResultReadinessPort,
            bidNoticeResultStagePolicy,
            clock,
            mock(kr.co.mate.mate_api.application.service.bid.collectioncoverage.NaraCollectionCoverageService::class.java),
            rangeLinks,
            mock(kr.co.mate.mate_api.application.service.bid.collectionrange.NaraRangeWriteFenceService::class.java),
        )

    @Test
    @DisplayName("수집 실행 생성 요청을 저장 command로 바꾸고 결과를 반환한다")
    fun create_validCommand_savesRunAndReturnsResult() {
        var capturedCommand: NaraCollectionRunSaveCommand? = null
        doAnswer { invocation ->
            capturedCommand = invocation.getArgument(0)
            saveResult(duplicate = false)
        }.`when`(port).saveIfAbsent(anySaveCommand())

        val result = service.create(createCommand(collectionRunKey = "  $COLLECTION_RUN_KEY  "))

        val command = requireNotNull(capturedCommand)
        assertThat(command.collectionRunKey).isEqualTo(COLLECTION_RUN_KEY)
        assertThat(command.collectionMode).isEqualTo(NaraCollectionMode.INCREMENTAL)
        assertThat(command.windowStart).isEqualTo(OffsetDateTime.parse("2026-07-07T10:00:00+09:00"))
        assertThat(command.windowEnd).isEqualTo(OffsetDateTime.parse("2026-07-07T10:29:59+09:00"))
        assertThat(command.operations).containsExactly(NaraCollectionRunOperation.BID_NOTICE_LIST, NaraCollectionRunOperation.LICENSE_LIMIT)
        assertThat(command.startedAt).isEqualTo(OffsetDateTime.parse("2026-07-07T10:00:00+09:00"))
        assertThat(result.collectionRunId).isEqualTo(1)
        assertThat(result.duplicate).isFalse()
        assertThat(result.operations).hasSize(2)
    }

    @Test
    fun boundRunCannotBypassAttemptTerminalThroughLegacyCompleteOrFail() {
        org.mockito.Mockito.`when`(rangeLinks.findRunLink(1)).thenReturn(
            kr.co.mate.mate_api.application.port.out.bid.collectionrange.NaraRangeRunWriteLink(
                1,
                3,
                2,
                true,
                null,
                null,
                NaraCollectionRunOperationStatus.PENDING,
                NaraCollectionRunStatus.RUNNING,
            ),
        )
        for (action in listOf<() -> Unit>(
            { service.complete(NaraCollectionRunOperationCompleteCommand(1, NaraCollectionRunOperation.BID_NOTICE_LIST)) },
            { service.fail(NaraCollectionRunOperationFailureCommand(1, NaraCollectionRunOperation.BID_NOTICE_LIST, "TEST", "test")) },
        )) {
            assertThatThrownBy(action)
                .isInstanceOf(MateException::class.java)
                .hasFieldOrPropertyWithValue("errorCode", kr.co.mate.mate_api.global.exception.NaraRangeCollectionErrorCode.WRITE_FENCED)
        }
        verifyNoInteractions(operationPublicationCoordinator, port)
    }

    @Test
    @DisplayName("수집 시간 범위가 역전되면 입력 오류로 거부한다")
    fun create_invalidWindow_throwsMateException() {
        assertThatThrownBy {
            service.create(
                createCommand(
                    windowStart = OffsetDateTime.parse("2026-07-07T10:30:00+09:00"),
                    windowEnd = OffsetDateTime.parse("2026-07-07T10:00:00+09:00"),
                ),
            )
        }.isInstanceOf(MateException::class.java)

        verifyNoInteractions(port, operationPublicationCoordinator)
    }

    @Test
    @DisplayName("수집 실행 키가 blank면 입력 오류로 거부한다")
    fun create_blankCollectionRunKey_throwsMateException() {
        assertThatThrownBy {
            service.create(createCommand(collectionRunKey = "   "))
        }.isInstanceOf(MateException::class.java)

        verifyNoInteractions(port, operationPublicationCoordinator)
    }

    @Test
    @DisplayName("수집 작업 목록이 비어 있으면 입력 오류로 거부한다")
    fun create_emptyOperations_throwsMateException() {
        assertThatThrownBy {
            service.create(createCommand(operations = emptyList()))
        }.isInstanceOf(MateException::class.java)

        verifyNoInteractions(port, operationPublicationCoordinator)
    }

    @Test
    @DisplayName("수집 작업 목록에 중복 작업이 있으면 입력 오류로 거부한다")
    fun create_duplicateOperations_throwsMateException() {
        assertThatThrownBy {
            service.create(
                createCommand(
                    operations =
                        listOf(
                            NaraCollectionRunOperation.LICENSE_LIMIT,
                            NaraCollectionRunOperation.LICENSE_LIMIT,
                        ),
                ),
            )
        }.isInstanceOf(MateException::class.java)

        verifyNoInteractions(port, operationPublicationCoordinator)
    }

    @Test
    @DisplayName("수집 작업 완료 요청을 저장 command로 바꾸고 결과를 반환한다")
    fun complete_validCommand_savesCompletionAndReturnsResult() {
        var capturedCommand: NaraCollectionRunOperationCompleteSaveCommand? = null
        doAnswer { invocation ->
            capturedCommand = invocation.getArgument(0)
            completeResult(duplicate = false)
        }.`when`(operationPublicationCoordinator).completeAndProject(anyCompleteSaveCommand())

        val result =
            service.complete(
                NaraCollectionRunOperationCompleteCommand(
                    collectionRunId = 1L,
                    operation = NaraCollectionRunOperation.LICENSE_LIMIT,
                ),
            )

        val command = requireNotNull(capturedCommand)
        assertThat(command.collectionRunId).isEqualTo(1L)
        assertThat(command.operation).isEqualTo(NaraCollectionRunOperation.LICENSE_LIMIT)
        assertThat(command.completedAt).isEqualTo(OffsetDateTime.parse("2026-07-07T10:00:00+09:00"))
        assertThat(result.collectionRunId).isEqualTo(1L)
        assertThat(result.runStatus).isEqualTo(NaraCollectionRunStatus.COMPLETED)
        assertThat(result.operation).isEqualTo(NaraCollectionRunOperation.LICENSE_LIMIT)
        assertThat(result.operationStatus).isEqualTo(NaraCollectionRunOperationStatus.COMPLETED)
        assertThat(result.totalNoticeCount).isEqualTo(3)
        assertThat(result.hasRowsCount).isEqualTo(2)
        assertThat(result.noRowsCount).isEqualTo(1)
        assertThat(result.failedCount).isZero()
        assertThat(result.duplicate).isFalse()
    }

    @Test
    @DisplayName("수집 작업 완료 요청의 collectionRunId가 양수가 아니면 입력 오류로 거부한다")
    fun complete_nonPositiveCollectionRunId_throwsMateException() {
        assertThatThrownBy {
            service.complete(
                NaraCollectionRunOperationCompleteCommand(
                    collectionRunId = 0L,
                    operation = NaraCollectionRunOperation.LICENSE_LIMIT,
                ),
            )
        }.isInstanceOf(MateException::class.java)

        verifyNoInteractions(port, operationPublicationCoordinator)
    }

    @Test
    @DisplayName("수집 작업 실패 요청의 안전한 오류 정보를 정규화해 현재 시각과 함께 저장한다")
    fun fail_validCommand_savesFailureAndReturnsTerminatedOperations() {
        var capturedCommand: NaraCollectionRunOperationFailureSaveCommand? = null
        doAnswer { invocation ->
            capturedCommand = invocation.getArgument(0)
            NaraCollectionRunOperationFailureSaveResult(
                collectionRunId = 1L,
                runStatus = NaraCollectionRunStatus.FAILED,
                operation = NaraCollectionRunOperation.LICENSE_LIMIT,
                operationStatus = NaraCollectionRunOperationStatus.FAILED,
                skippedOperations = listOf(NaraCollectionRunOperation.BASE_AMOUNT),
                abortedOperations = listOf(NaraCollectionRunOperation.PARTICIPATION_REGION),
                duplicate = false,
            )
        }.`when`(operationPublicationCoordinator).failAndProject(anyFailureSaveCommand())

        val result =
            service.fail(
                NaraCollectionRunOperationFailureCommand(
                    collectionRunId = 1L,
                    operation = NaraCollectionRunOperation.LICENSE_LIMIT,
                    errorCode = " AIRFLOW_TASK_FAILED ",
                    errorMessage = " 수집 실패 ",
                ),
            )

        val savedCommand = requireNotNull(capturedCommand)
        assertThat(savedCommand.errorCode).isEqualTo("AIRFLOW_TASK_FAILED")
        assertThat(savedCommand.errorMessage).isEqualTo("수집 실패")
        assertThat(savedCommand.failedAt).isEqualTo(OffsetDateTime.parse("2026-07-07T10:00:00+09:00"))
        assertThat(result.skippedOperations).containsExactly(NaraCollectionRunOperation.BASE_AMOUNT)
        assertThat(result.abortedOperations).containsExactly(NaraCollectionRunOperation.PARTICIPATION_REGION)
    }

    @Test
    @DisplayName("작업 실패 요청의 collectionRunId가 양수가 아니면 저장소를 호출하지 않는다")
    fun fail_nonPositiveCollectionRunId_rejectsBeforePortCall() {
        assertInvalidFailure(
            NaraCollectionRunOperationFailureCommand(
                collectionRunId = 0,
                operation = NaraCollectionRunOperation.BASE_AMOUNT,
                errorCode = "AIRFLOW_TASK_FAILED",
                errorMessage = "실패",
            ),
        )

        verifyNoInteractions(port, operationPublicationCoordinator)
    }

    @Test
    @DisplayName("오류 코드는 대문자로 시작하는 안전한 문자와 100자 길이만 허용한다")
    fun fail_invalidErrorCode_rejectsEveryUnsafeBoundary() {
        val invalidCodes =
            listOf(
                "",
                " ",
                "lowercase",
                "1STARTS_WITH_NUMBER",
                "HAS SPACE",
                "HAS/SLASH",
                "A" + "B".repeat(100),
            )

        invalidCodes.forEach { errorCode ->
            assertInvalidFailure(
                NaraCollectionRunOperationFailureCommand(
                    collectionRunId = 1,
                    operation = NaraCollectionRunOperation.BASE_AMOUNT,
                    errorCode = errorCode,
                    errorMessage = "실패",
                ),
            )
        }

        verifyNoInteractions(port, operationPublicationCoordinator)
    }

    @Test
    @DisplayName("오류 요약은 trim 후 1자 이상 1000자 이하여야 한다")
    fun fail_invalidErrorMessage_rejectsBlankAndOverLimit() {
        listOf("", "   ", "가".repeat(1_001)).forEach { errorMessage ->
            assertInvalidFailure(
                NaraCollectionRunOperationFailureCommand(
                    collectionRunId = 1,
                    operation = NaraCollectionRunOperation.BASE_AMOUNT,
                    errorCode = "AIRFLOW_TASK_FAILED",
                    errorMessage = errorMessage,
                ),
            )
        }

        verifyNoInteractions(port, operationPublicationCoordinator)
    }

    private fun createCommand(
        collectionRunKey: String = COLLECTION_RUN_KEY,
        windowStart: OffsetDateTime = OffsetDateTime.parse("2026-07-07T10:00:00+09:00"),
        windowEnd: OffsetDateTime = OffsetDateTime.parse("2026-07-07T10:29:59+09:00"),
        operations: List<NaraCollectionRunOperation> =
            listOf(NaraCollectionRunOperation.BID_NOTICE_LIST, NaraCollectionRunOperation.LICENSE_LIMIT),
    ): NaraCollectionRunCreateCommand =
        NaraCollectionRunCreateCommand(
            collectionRunKey = collectionRunKey,
            collectionMode = NaraCollectionMode.INCREMENTAL,
            windowStart = windowStart,
            windowEnd = windowEnd,
            operations = operations,
        )

    private fun saveResult(duplicate: Boolean): NaraCollectionRunSaveResult =
        NaraCollectionRunSaveResult(
            collectionRunId = 1,
            collectionRunKey = COLLECTION_RUN_KEY,
            status = NaraCollectionRunStatus.RUNNING,
            operations =
                listOf(
                    NaraCollectionRunOperationSaveResult(
                        operation = NaraCollectionRunOperation.BID_NOTICE_LIST,
                        status = NaraCollectionRunOperationStatus.PENDING,
                    ),
                    NaraCollectionRunOperationSaveResult(
                        operation = NaraCollectionRunOperation.LICENSE_LIMIT,
                        status = NaraCollectionRunOperationStatus.PENDING,
                    ),
                ),
            duplicate = duplicate,
        )

    private fun completeResult(duplicate: Boolean): NaraCollectionRunOperationCompleteSaveResult =
        NaraCollectionRunOperationCompleteSaveResult(
            collectionRunId = 1L,
            runStatus = NaraCollectionRunStatus.COMPLETED,
            operation = NaraCollectionRunOperation.LICENSE_LIMIT,
            operationStatus = NaraCollectionRunOperationStatus.COMPLETED,
            totalNoticeCount = 3,
            hasRowsCount = 2,
            noRowsCount = 1,
            failedCount = 0,
            duplicate = duplicate,
        )

    private fun anySaveCommand(): NaraCollectionRunSaveCommand = any(NaraCollectionRunSaveCommand::class.java) ?: saveCommandPlaceholder()

    private fun anyCompleteSaveCommand(): NaraCollectionRunOperationCompleteSaveCommand =
        any(NaraCollectionRunOperationCompleteSaveCommand::class.java) ?: completeSaveCommandPlaceholder()

    private fun anyFailureSaveCommand(): NaraCollectionRunOperationFailureSaveCommand =
        any(NaraCollectionRunOperationFailureSaveCommand::class.java) ?: failureSaveCommandPlaceholder()

    private fun saveCommandPlaceholder(): NaraCollectionRunSaveCommand =
        NaraCollectionRunSaveCommand(
            collectionRunKey = COLLECTION_RUN_KEY,
            collectionMode = NaraCollectionMode.INCREMENTAL,
            windowStart = OffsetDateTime.parse("2026-07-07T10:00:00+09:00"),
            windowEnd = OffsetDateTime.parse("2026-07-07T10:29:59+09:00"),
            operations = listOf(NaraCollectionRunOperation.BID_NOTICE_LIST),
            startedAt = OffsetDateTime.parse("2026-07-07T10:00:00+09:00"),
        )

    private fun completeSaveCommandPlaceholder(): NaraCollectionRunOperationCompleteSaveCommand =
        NaraCollectionRunOperationCompleteSaveCommand(
            collectionRunId = 1L,
            operation = NaraCollectionRunOperation.LICENSE_LIMIT,
            completedAt = OffsetDateTime.parse("2026-07-07T10:00:00+09:00"),
        )

    private fun failureSaveCommandPlaceholder(): NaraCollectionRunOperationFailureSaveCommand =
        NaraCollectionRunOperationFailureSaveCommand(
            collectionRunId = 1L,
            operation = NaraCollectionRunOperation.LICENSE_LIMIT,
            errorCode = "AIRFLOW_TASK_FAILED",
            errorMessage = "수집 실패",
            failedAt = OffsetDateTime.parse("2026-07-07T10:00:00+09:00"),
        )

    private fun assertInvalidFailure(command: NaraCollectionRunOperationFailureCommand) {
        assertThatThrownBy { service.fail(command) }
            .isInstanceOfSatisfying(MateException::class.java) {
                assertThat(it.errorCode).isEqualTo(GlobalErrorCode.INVALID_INPUT_VALUE)
            }
    }

    private companion object {
        private const val COLLECTION_RUN_KEY = "nara-20260707-1000-1029-incremental"
    }
}

package kr.co.mate.mate_api.application.service.bid.collectionrun

import kr.co.mate.mate_api.application.port.input.bid.collectionrun.NaraCollectionRunCreateCommand
import kr.co.mate.mate_api.application.port.input.bid.collectionrun.NaraCollectionRunOperationCompleteCommand
import kr.co.mate.mate_api.application.port.out.bid.collectionrun.NaraCollectionRunOperationReadinessContextPort
import kr.co.mate.mate_api.application.port.out.bid.collectionrun.NaraCollectionRunPort
import kr.co.mate.mate_api.application.port.out.bid.collectionrun.command.NaraCollectionRunOperationCompleteSaveCommand
import kr.co.mate.mate_api.application.port.out.bid.collectionrun.command.NaraCollectionRunSaveCommand
import kr.co.mate.mate_api.application.port.out.bid.collectionrun.result.NaraCollectionRunOperationCompleteSaveResult
import kr.co.mate.mate_api.application.port.out.bid.collectionrun.result.NaraCollectionRunOperationSaveResult
import kr.co.mate.mate_api.application.port.out.bid.collectionrun.result.NaraCollectionRunSaveResult
import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.NaraSourcePayloadJobReadinessPort
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionMode
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperation
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperationStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunStatus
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
    private val port: NaraCollectionRunPort = mock()
    private val readinessContextPort: NaraCollectionRunOperationReadinessContextPort = mock()
    private val sourcePayloadJobReadinessPort: NaraSourcePayloadJobReadinessPort = mock()
    private val clock: Clock = Clock.fixed(Instant.parse("2026-07-07T01:00:00Z"), ZoneId.of("Asia/Seoul"))
    private val service = NaraCollectionRunService(port, readinessContextPort, sourcePayloadJobReadinessPort, clock)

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

        verifyNoInteractions(port)
    }

    @Test
    @DisplayName("수집 실행 키가 blank면 입력 오류로 거부한다")
    fun create_blankCollectionRunKey_throwsMateException() {
        assertThatThrownBy {
            service.create(createCommand(collectionRunKey = "   "))
        }.isInstanceOf(MateException::class.java)

        verifyNoInteractions(port)
    }

    @Test
    @DisplayName("수집 작업 목록이 비어 있으면 입력 오류로 거부한다")
    fun create_emptyOperations_throwsMateException() {
        assertThatThrownBy {
            service.create(createCommand(operations = emptyList()))
        }.isInstanceOf(MateException::class.java)

        verifyNoInteractions(port)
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

        verifyNoInteractions(port)
    }

    @Test
    @DisplayName("수집 작업 완료 요청을 저장 command로 바꾸고 결과를 반환한다")
    fun complete_validCommand_savesCompletionAndReturnsResult() {
        var capturedCommand: NaraCollectionRunOperationCompleteSaveCommand? = null
        doAnswer { invocation ->
            capturedCommand = invocation.getArgument(0)
            completeResult(duplicate = false)
        }.`when`(port).completeOperation(anyCompleteSaveCommand())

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

        verifyNoInteractions(port)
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

    private companion object {
        private const val COLLECTION_RUN_KEY = "nara-20260707-1000-1029-incremental"
    }
}

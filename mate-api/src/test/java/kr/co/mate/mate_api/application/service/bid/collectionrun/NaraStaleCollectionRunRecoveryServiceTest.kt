package kr.co.mate.mate_api.application.service.bid.collectionrun

import kr.co.mate.mate_api.application.port.input.bid.collectionrun.NaraCollectionRunOperationFailureCommand
import kr.co.mate.mate_api.application.port.input.bid.collectionrun.NaraCollectionRunOperationFailureResult
import kr.co.mate.mate_api.application.port.input.bid.collectionrun.NaraCollectionRunOperationFailureUseCase
import kr.co.mate.mate_api.application.port.out.bid.collectionrun.NaraStaleCollectionRunOperation
import kr.co.mate.mate_api.application.port.out.bid.collectionrun.NaraStaleCollectionRunPort
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperation
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperationStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunStatus
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import java.time.Clock
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneOffset

class NaraStaleCollectionRunRecoveryServiceTest {
    @DisplayName("현재 시각에서 24시간 전보다 먼저 만든 실행의 열린 작업을 최대 100건 조회한다")
    @Test
    fun recover_queriesRunsCreatedMoreThanOneDayAgo() {
        var createdBefore: OffsetDateTime? = null
        var limit: Int? = null
        val port =
            NaraStaleCollectionRunPort { before, max ->
                createdBefore = before
                limit = max
                emptyList()
            }
        val service = NaraStaleCollectionRunRecoveryService(port, RecordingFailureUseCase(), CLOCK)

        val count = service.recover()

        assertThat(count).isZero()
        assertThat(createdBefore).isEqualTo(NOW.minusHours(24))
        assertThat(limit).isEqualTo(100)
    }

    @DisplayName("멈춘 실행의 작업을 선행 작업부터 파이프라인 실패 보고와 같은 실패 처리로 닫는다")
    @Test
    fun recover_closesOpenOperationsInOperationOrder() {
        val port =
            NaraStaleCollectionRunPort { _, _ ->
                listOf(
                    NaraStaleCollectionRunOperation(10L, NaraCollectionRunOperation.LICENSE_LIMIT),
                    NaraStaleCollectionRunOperation(10L, NaraCollectionRunOperation.BID_NOTICE_LIST),
                    NaraStaleCollectionRunOperation(20L, NaraCollectionRunOperation.BASE_AMOUNT),
                )
            }
        val failureUseCase = RecordingFailureUseCase()
        val service = NaraStaleCollectionRunRecoveryService(port, failureUseCase, CLOCK)

        val count = service.recover()

        assertThat(count).isEqualTo(3)
        assertThat(failureUseCase.commands.map { it.collectionRunId to it.operation }).containsExactly(
            10L to NaraCollectionRunOperation.BID_NOTICE_LIST,
            10L to NaraCollectionRunOperation.LICENSE_LIMIT,
            20L to NaraCollectionRunOperation.BASE_AMOUNT,
        )
        assertThat(failureUseCase.commands).allSatisfy { command ->
            assertThat(command.errorCode).isEqualTo("STALE_COLLECTION_RUN_ABANDONED")
            assertThat(command.errorMessage).isNotBlank()
            assertThat(command.rangeOwnership).isNull()
        }
    }

    @DisplayName("한 작업을 닫다 실패해도 나머지 실행의 작업은 계속 닫는다")
    @Test
    fun recover_continuesAfterOneCloseFails() {
        val port =
            NaraStaleCollectionRunPort { _, _ ->
                listOf(
                    NaraStaleCollectionRunOperation(10L, NaraCollectionRunOperation.BID_RESULT),
                    NaraStaleCollectionRunOperation(20L, NaraCollectionRunOperation.BASE_AMOUNT),
                )
            }
        val failureUseCase = RecordingFailureUseCase(failingRunIds = setOf(10L))
        val service = NaraStaleCollectionRunRecoveryService(port, failureUseCase, CLOCK)

        val count = service.recover()

        assertThat(count).isEqualTo(2)
        assertThat(failureUseCase.commands.map { it.collectionRunId }).containsExactly(10L, 20L)
    }

    private class RecordingFailureUseCase(
        private val failingRunIds: Set<Long> = emptySet(),
    ) : NaraCollectionRunOperationFailureUseCase {
        val commands = mutableListOf<NaraCollectionRunOperationFailureCommand>()

        override fun fail(command: NaraCollectionRunOperationFailureCommand): NaraCollectionRunOperationFailureResult {
            commands += command
            if (command.collectionRunId in failingRunIds) throw IllegalStateException("닫기 실패")
            return NaraCollectionRunOperationFailureResult(
                collectionRunId = command.collectionRunId,
                runStatus = NaraCollectionRunStatus.FAILED,
                operation = command.operation,
                operationStatus = NaraCollectionRunOperationStatus.FAILED,
                skippedOperations = emptyList(),
                abortedOperations = emptyList(),
                duplicate = false,
            )
        }
    }

    private companion object {
        private val NOW = OffsetDateTime.of(2026, 12, 15, 4, 0, 0, 0, ZoneOffset.UTC)
        private val CLOCK = Clock.fixed(Instant.from(NOW), ZoneOffset.UTC)
    }
}

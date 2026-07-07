package kr.co.mate.mate_api.application.service.bid.collectionrun

import kr.co.mate.mate_api.application.port.input.bid.collectionrun.NaraCollectionRunCreateCommand
import kr.co.mate.mate_api.application.port.input.bid.collectionrun.NaraCollectionRunCreateResult
import kr.co.mate.mate_api.application.port.input.bid.collectionrun.NaraCollectionRunCreateUseCase
import kr.co.mate.mate_api.application.port.input.bid.collectionrun.NaraCollectionRunOperationCompleteCommand
import kr.co.mate.mate_api.application.port.input.bid.collectionrun.NaraCollectionRunOperationCompleteResult
import kr.co.mate.mate_api.application.port.input.bid.collectionrun.NaraCollectionRunOperationCompleteUseCase
import kr.co.mate.mate_api.application.port.input.bid.collectionrun.NaraCollectionRunOperationResult
import kr.co.mate.mate_api.application.port.out.bid.collectionrun.NaraCollectionRunPort
import kr.co.mate.mate_api.application.port.out.bid.collectionrun.command.NaraCollectionRunOperationCompleteSaveCommand
import kr.co.mate.mate_api.application.port.out.bid.collectionrun.command.NaraCollectionRunSaveCommand
import kr.co.mate.mate_api.application.port.out.bid.collectionrun.result.NaraCollectionRunOperationCompleteSaveResult
import kr.co.mate.mate_api.application.port.out.bid.collectionrun.result.NaraCollectionRunOperationSaveResult
import kr.co.mate.mate_api.application.port.out.bid.collectionrun.result.NaraCollectionRunSaveResult
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.OffsetDateTime

/**
 * 나라장터 수집 실행 묶음 생성을 조립하는 application service다.
 */
@Service
@Transactional(readOnly = true)
class NaraCollectionRunService(
    private val port: NaraCollectionRunPort,
    private val clock: Clock,
) : NaraCollectionRunCreateUseCase,
    NaraCollectionRunOperationCompleteUseCase {
    /**
     * 수집 실행 묶음을 만들고 요청한 작업들을 대기 상태로 등록한다.
     */
    @Transactional
    override fun create(command: NaraCollectionRunCreateCommand): NaraCollectionRunCreateResult {
        command.validate()

        return port
            .saveIfAbsent(command.toSaveCommand(startedAt = OffsetDateTime.now(clock)))
            .toCreateResult()
    }

    /**
     * 수집 실행 안의 특정 작업을 완료 처리한다.
     */
    @Transactional
    override fun complete(command: NaraCollectionRunOperationCompleteCommand): NaraCollectionRunOperationCompleteResult {
        if (command.collectionRunId <= 0) {
            invalidInput("collectionRunId는 양수여야 합니다.")
        }

        return port
            .completeOperation(command.toSaveCommand(completedAt = OffsetDateTime.now(clock)))
            .toCompleteResult()
    }

    private fun NaraCollectionRunCreateCommand.validate() {
        if (collectionRunKey.isBlank()) {
            invalidInput("collectionRunKey는 비어 있을 수 없습니다.")
        }
        if (operations.isEmpty()) {
            invalidInput("operations는 하나 이상 필요합니다.")
        }
        if (operations.distinct().size != operations.size) {
            invalidInput("operations에는 같은 작업을 중복해서 넣을 수 없습니다.")
        }
        if (windowStart.isAfter(windowEnd)) {
            invalidInput("windowStart는 windowEnd보다 늦을 수 없습니다.")
        }
    }

    private fun NaraCollectionRunCreateCommand.toSaveCommand(startedAt: OffsetDateTime): NaraCollectionRunSaveCommand =
        NaraCollectionRunSaveCommand(
            collectionRunKey = collectionRunKey.trim(),
            collectionMode = collectionMode,
            windowStart = windowStart.toApplicationOffsetDateTime(),
            windowEnd = windowEnd.toApplicationOffsetDateTime(),
            operations = operations.distinct(),
            startedAt = startedAt,
        )

    private fun OffsetDateTime.toApplicationOffsetDateTime(): OffsetDateTime = atZoneSameInstant(clock.zone).toOffsetDateTime()

    private fun NaraCollectionRunOperationCompleteCommand.toSaveCommand(
        completedAt: OffsetDateTime,
    ): NaraCollectionRunOperationCompleteSaveCommand =
        NaraCollectionRunOperationCompleteSaveCommand(
            collectionRunId = collectionRunId,
            operation = operation,
            completedAt = completedAt,
        )

    private fun NaraCollectionRunSaveResult.toCreateResult(): NaraCollectionRunCreateResult =
        NaraCollectionRunCreateResult(
            collectionRunId = collectionRunId,
            collectionRunKey = collectionRunKey,
            status = status,
            operations = operations.map { it.toOperationResult() },
            duplicate = duplicate,
        )

    private fun NaraCollectionRunOperationSaveResult.toOperationResult(): NaraCollectionRunOperationResult =
        NaraCollectionRunOperationResult(
            operation = operation,
            status = status,
        )

    private fun NaraCollectionRunOperationCompleteSaveResult.toCompleteResult(): NaraCollectionRunOperationCompleteResult =
        NaraCollectionRunOperationCompleteResult(
            collectionRunId = collectionRunId,
            runStatus = runStatus,
            operation = operation,
            operationStatus = operationStatus,
            totalNoticeCount = totalNoticeCount,
            hasRowsCount = hasRowsCount,
            noRowsCount = noRowsCount,
            failedCount = failedCount,
            duplicate = duplicate,
        )

    private fun invalidInput(message: String): Nothing =
        throw MateException(
            GlobalErrorCode.INVALID_INPUT_VALUE,
            message,
        )
}

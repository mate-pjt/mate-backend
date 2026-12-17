package kr.co.mate.mate_api.application.service.bid.collectionrun

import kr.co.mate.mate_api.application.port.input.bid.collectionrun.NaraCollectionRunOperationFailureCommand
import kr.co.mate.mate_api.application.port.input.bid.collectionrun.NaraCollectionRunOperationFailureUseCase
import kr.co.mate.mate_api.application.port.input.bid.collectionrun.NaraStaleCollectionRunRecoveryUseCase
import kr.co.mate.mate_api.application.port.out.bid.collectionrun.NaraStaleCollectionRunPort
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperation
import kr.co.mate.mate_api.domain.bid.service.NaraCollectionRunOperationSequence
import kr.co.mate.mate_api.global.logging.AppLog
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import java.time.Clock
import java.time.Duration
import java.time.OffsetDateTime

/**
 * 파이프라인이 끝내지 못한 수집 실행을 파이프라인 실패 보고와 같은 절차로 닫는다.
 *
 * 실행 생성 응답이 시간 초과로 끊기면 파이프라인은 실행 번호를 몰라 실패를 알릴 수 없고, 실행이 대기 상태로 남아
 * 그 실행에 묶인 공고가 재확인·개찰결과 수집 대상에서 계속 빠진다. 정상 실행은 길어도 6시간 안에 끝나므로
 * 24시간이 지난 실행만 버려진 것으로 본다.
 */
@Service
class NaraStaleCollectionRunRecoveryService(
    private val staleCollectionRunPort: NaraStaleCollectionRunPort,
    private val failureUseCase: NaraCollectionRunOperationFailureUseCase,
    private val clock: Clock,
) : NaraStaleCollectionRunRecoveryUseCase {
    /**
     * 오래 끝나지 않은 실행의 작업을 앞선 작업부터 실패로 닫는다. 작업마다 독립된 데이터베이스 작업으로 처리해
     * 한 건이 실패해도 나머지는 계속 닫는다.
     *
     * @return 이번 실행에서 실패로 닫으려고 시도한 작업 수
     */
    override fun recover(): Int {
        val createdBefore = OffsetDateTime.now(clock).minus(STALE_AFTER)
        val openOperations = staleCollectionRunPort.findOpenOperations(createdBefore, RECOVERY_BATCH_SIZE)
        openOperations
            .groupBy { it.collectionRunId }
            .forEach { (collectionRunId, operations) ->
                // 선행 작업이 끝나야 후속 작업을 실패로 닫을 수 있으므로 정해진 작업 순서대로 닫는다.
                NaraCollectionRunOperationSequence
                    .orderedRegistered(operations.map { it.operation }.toSet())
                    .forEach { operation -> close(collectionRunId, operation) }
            }
        return openOperations.size
    }

    private fun close(
        collectionRunId: Long,
        operation: NaraCollectionRunOperation,
    ) {
        try {
            failureUseCase.fail(
                NaraCollectionRunOperationFailureCommand(
                    collectionRunId = collectionRunId,
                    operation = operation,
                    errorCode = STALE_ERROR_CODE,
                    errorMessage = STALE_ERROR_MESSAGE,
                ),
            )
        } catch (exception: RuntimeException) {
            AppLog.warn(
                log,
                "NARA_STALE_COLLECTION_RUN_CLOSE_FAILED",
                "오래 끝나지 않은 수집 작업을 닫지 못했습니다. collectionRunId=$collectionRunId, operation=$operation, " +
                    "reason=${exception.message}",
            )
        }
    }

    private companion object {
        private val log = LoggerFactory.getLogger(NaraStaleCollectionRunRecoveryService::class.java)
        private val STALE_AFTER = Duration.ofHours(24)
        private const val RECOVERY_BATCH_SIZE = 100
        private const val STALE_ERROR_CODE = "STALE_COLLECTION_RUN_ABANDONED"
        private const val STALE_ERROR_MESSAGE = "24시간 넘게 끝나지 않은 수집 실행을 자동으로 실패 처리했습니다."
    }
}

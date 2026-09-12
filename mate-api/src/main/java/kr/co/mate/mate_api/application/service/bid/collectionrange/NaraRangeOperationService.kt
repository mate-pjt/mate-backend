package kr.co.mate.mate_api.application.service.bid.collectionrange

import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangeOperationCommand
import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangeOperationFailureCommand
import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangeOperationUseCase
import kr.co.mate.mate_api.application.port.input.bid.collectionrun.NaraCollectionRunOperationCompleteCommand
import kr.co.mate.mate_api.application.port.input.bid.collectionrun.NaraCollectionRunOperationCompleteResult
import kr.co.mate.mate_api.application.port.input.bid.collectionrun.NaraCollectionRunOperationCompleteUseCase
import kr.co.mate.mate_api.application.port.input.bid.collectionrun.NaraCollectionRunOperationFailureCommand
import kr.co.mate.mate_api.application.port.input.bid.collectionrun.NaraCollectionRunOperationFailureResult
import kr.co.mate.mate_api.application.port.input.bid.collectionrun.NaraCollectionRunOperationFailureUseCase
import kr.co.mate.mate_api.application.port.out.bid.collectionrange.NaraRangeAttemptPort
import kr.co.mate.mate_api.application.port.out.bid.collectionrange.NaraRangeInitialTargetStorePort
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperation
import kr.co.mate.mate_api.global.exception.MateException
import kr.co.mate.mate_api.global.exception.NaraRangeCollectionErrorCode
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional

/** 요청 identity를 대조하고 동일 RC transaction의 기존 완료/실패 경계에 전달한다. */
@Service
@Transactional(isolation = Isolation.READ_COMMITTED)
class NaraRangeOperationService(
    private val attempts: NaraRangeAttemptPort,
    private val completion: NaraCollectionRunOperationCompleteUseCase,
    private val failure: NaraCollectionRunOperationFailureUseCase,
    private val initialTargets: NaraRangeInitialTargetStorePort,
) : NaraRangeOperationUseCase {
    override fun complete(command: NaraRangeOperationCommand): NaraCollectionRunOperationCompleteResult {
        validate(command)
        validateInitialSelection(command)
        // 실제 owner의 잠금과 완료 근거 검산·게시·마지막 검산은 기존 완료 경계가 하나로 수행한다.
        return completion.complete(NaraCollectionRunOperationCompleteCommand(command.ownership.runId, command.operation, command.ownership))
    }

    /** 초기 선택·A 판정 누락을 일반 readiness의 0건 성공으로 처리하지 않는다. */
    private fun validateInitialSelection(command: NaraRangeOperationCommand) {
        val phases =
            when (command.operation) {
                NaraCollectionRunOperation.BASE_AMOUNT -> listOf("BASE_AMOUNT", "A_VALUE")
                NaraCollectionRunOperation.BID_RESULT -> listOf("BID_RESULT_SUMMARY")
                else -> emptyList()
            }
        phases.forEach { phase ->
            val snapshot =
                initialTargets.find(command.ownership.runId, phase)
                    ?: throw MateException(NaraRangeCollectionErrorCode.CLAIM_CONFLICT)
            if (snapshot.blockedNoticeCount != 0) throw MateException(NaraRangeCollectionErrorCode.CLAIM_CONFLICT)
        }
    }

    override fun fail(command: NaraRangeOperationFailureCommand): NaraCollectionRunOperationFailureResult {
        validate(command.identity)
        return failure.fail(
            NaraCollectionRunOperationFailureCommand(
                command.identity.ownership.runId,
                command.identity.operation,
                command.errorCode,
                command.errorMessage,
                command.identity.ownership,
            ),
        )
    }

    /** identity 입력을 먼저 대조하되 현재 처리권 검산은 이 비잠금 읽기로 대체하지 않는다. */
    private fun validate(command: NaraRangeOperationCommand) {
        val owner = command.ownership
        if (command.requestId <= 0 || command.targetId <= 0 || owner.attemptId <= 0 || owner.runId <= 0 || owner.generation <= 0) {
            throw MateException(NaraRangeCollectionErrorCode.INVALID_INPUT)
        }
        val binding = attempts.findAttempt(owner.attemptId) ?: throw MateException(NaraRangeCollectionErrorCode.NOT_FOUND)
        if (binding.targetId != command.targetId || binding.targetIdentity.requestId != command.requestId) {
            throw MateException(NaraRangeCollectionErrorCode.CLAIM_CONFLICT)
        }
    }
}

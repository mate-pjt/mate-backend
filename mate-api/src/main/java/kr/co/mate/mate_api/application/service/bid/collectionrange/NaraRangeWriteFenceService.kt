package kr.co.mate.mate_api.application.service.bid.collectionrange

import kr.co.mate.mate_api.application.port.out.bid.collectioncoverage.NaraCollectionCoveragePort
import kr.co.mate.mate_api.application.port.out.bid.collectionrange.NaraRangeAttemptPort
import kr.co.mate.mate_api.application.port.out.bid.collectionrange.NaraRangeJobWriteLink
import kr.co.mate.mate_api.application.port.out.bid.collectionrange.NaraRangeReservationPort
import kr.co.mate.mate_api.application.port.out.bid.collectionrange.NaraRangeWriteLinkagePort
import kr.co.mate.mate_api.application.port.out.bid.collectionrun.NaraCollectionRunOperationAcceptancePort
import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.result.NaraSourcePayloadJobClaimResult
import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.result.NaraSourcePayloadJobExhaustedCandidateResult
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeAttemptTerminal
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeCollectionProfile
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeOperationWritePolicy
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeReservationStatus
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeRunWriteMode
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeTargetStatus
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeTerminalGroupOutcome
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeTerminalOutcome
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeWriteFencePolicy
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeWriteOwnership
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeWritePurpose
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperation
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperationStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunStatus
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraSourcePayloadType
import kr.co.mate.mate_api.global.exception.MateException
import kr.co.mate.mate_api.global.exception.NaraRangeCollectionErrorCode
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import org.springframework.transaction.support.TransactionSynchronization
import org.springframework.transaction.support.TransactionSynchronizationManager
import java.time.Clock

/**
 * 실제 writer transaction 안에서 상위 잠금과 현재 처리권을 검산한다. job 잠금·DB 상태 변경은 호출자가 소유한다.
 * 모든 거절은 RuntimeException으로 전파해야 이미 수행한 conditional UPDATE까지 전체 rollback한다.
 */
@Service
@Transactional(propagation = Propagation.MANDATORY)
class NaraRangeWriteFenceService(
    private val links: NaraRangeWriteLinkagePort,
    private val attempts: NaraRangeAttemptPort,
    private val reservations: NaraRangeReservationPort,
    private val operations: NaraCollectionRunOperationAcceptancePort,
    private val coverage: NaraCollectionCoveragePort,
    private val clock: Clock,
) {
    /**
     * 요청이 지정한 run의 상위 잠금을 확보한다. bound run의 owner 누락은 허용하지 않는다.
     * @param runId 실제 요청 run ID다. standalone이면 null이다.
     * @param owner 원래 취득한 처리권이다. null 자체로 legacy를 판정하지 않는다.
     * @param operation 원문 또는 대상 snapshot이 실제로 속한 등록 단계다. 기존 목록 호출의 기본값은 유지한다.
     * @return 현재 transaction에서만 마지막 검산에 사용할 문맥이다.
     * @throws MateException 저장 손상 NRC010, 처리권 거절 NRC015, 실제 TX 모드 오류 NRC016이다.
     */
    fun beginForRun(
        runId: Long?,
        owner: NaraRangeWriteOwnership?,
        operation: NaraCollectionRunOperation = NaraCollectionRunOperation.BID_NOTICE_LIST,
    ): NaraRangeLockedWriteContext = begin(runId, null, owner, NaraRangeWritePurpose.OWNED_WRITE, operation)

    /**
     * 상세 포함 시도의 단계 자기전이 경계를 열며 원문 쓰기 허가와 구분한다.
     * @param runId 원래 claim에 연결된 실행이다.
     * @param owner 원래 취득한 처리권이며 현재 시간·예약 검산을 생략하지 않는다.
     * @param operation 완료/실패하거나 동일 결과를 복원할 실제 등록 단계다.
     * @return 같은 transaction의 단계 결과 검산에만 사용할 문맥이다.
     * @throws MateException 목록 전용·미등록 단계·잘못된 owner·만료는 거절한다.
     */
    fun beginForOperationEnd(
        runId: Long,
        owner: NaraRangeWriteOwnership,
        operation: NaraCollectionRunOperation,
    ): NaraRangeLockedWriteContext =
        begin(runId, null, owner, NaraRangeWritePurpose.OWNED_WRITE, operation, NaraRangeRunWriteMode.OPERATION_END)

    /**
     * 모든 단계 상태를 확정한 뒤 attempt 영수증을 쓸 수 있도록 상위 처리권을 잠근다.
     * @param runId 원래 연결 실행이다.
     * @param owner 최초 claim의 동일 처리권이다.
     * @return 최종 영수증 검산 전용 문맥이며 개별 원문 쓰기에 사용할 수 없다.
     * @throws MateException identity·예약·reset·만료 오류는 거절한다.
     */
    fun beginForAttemptEnd(
        runId: Long,
        owner: NaraRangeWriteOwnership,
    ): NaraRangeLockedWriteContext =
        begin(
            runId,
            null,
            owner,
            NaraRangeWritePurpose.OWNED_WRITE,
            NaraCollectionRunOperation.BID_NOTICE_LIST,
            NaraRangeRunWriteMode.ATTEMPT_END,
        )

    /**
     * 실제 단계 완료 결과와 저장 상태를 비교한 뒤 현재 owner를 다시 검산한다.
     * @param context 단계 종료 전용으로 생성한 같은 transaction 문맥이다.
     * @param status 저장 계층이 반환한 실제 단계 상태다.
     * @param runStatus 같은 저장 결과의 실행 전체 상태다.
     * @throws MateException 결과·저장 상태 불일치 또는 마지막 처리권 거절은 전체 rollback한다.
     */
    fun verifyAfterOperationEnd(
        context: NaraRangeLockedWriteContext,
        status: NaraCollectionRunOperationStatus,
        runStatus: NaraCollectionRunStatus,
    ) {
        requireContext(context)
        if (context.mode != NaraRangeRunWriteMode.OPERATION_END || context.job != null) invalid()
        val runId = context.ownership?.runId ?: invalid()
        if (operations.lockForPayloadIngestion(runId, context.operation) != status ||
            links.findRunLink(runId)?.runStatus != runStatus
        ) {
            invalid()
        }
        verifyCurrent(context)
    }

    /**
     * job의 persisted identity로 분류하고 group→target/attempt→run/op까지만 잠근다.
     * @param jobId 실제 선점 또는 확정할 job ID다.
     * @param owner 이미 취득한 owner이며 서버의 job 선점·소진 검산만 null을 허용한다.
     * @param purpose 서버의 job 선점·소진 검산과 기존 owner의 결과 쓰기를 구별한다. HTTP 입력으로 노출하지 않는다.
     * @return job row lock 이후 actual 결과 검산이 필요한 TX 전용 문맥이다.
     * @throws MateException 없음 NRC009, 저장 손상 NRC010, 처리권 거절 NRC015, TX 모드 오류 NRC016이다.
     */
    fun beginForJob(
        jobId: Long,
        owner: NaraRangeWriteOwnership?,
        purpose: NaraRangeWritePurpose,
    ): NaraRangeLockedWriteContext {
        requireTransaction()
        val job = links.findJobLink(jobId) ?: fail(NaraRangeCollectionErrorCode.NOT_FOUND)
        return begin(job.runId, job, owner, purpose)
    }

    /**
     * 호출자가 job을 잠근 뒤 얻은 실제 UPDATE returning 또는 locked row를 초기 연결과 대조한다.
     * @param context 같은 TX에서 상위 잠금을 확보한 문맥이다.
     * @param actual 호출자가 현재 processingToken으로 잠근 실제 job이다. 이 함수는 job 잠금을 대신 취하지 않는다.
     * @throws MateException 연결 손상 NRC010, 현재 권한 거절 NRC015, 잘못된 TX NRC016 모두 앞선 job UPDATE까지 rollback해야 한다.
     */
    fun verifyLockedJob(
        context: NaraRangeLockedWriteContext,
        actual: NaraSourcePayloadJobClaimResult,
    ) {
        requireContext(context)
        val expected = context.job ?: invalid()
        if (actual.jobId != expected.jobId ||
            actual.collectionRunId != expected.runId ||
            actual.payloadType != expected.payloadType ||
            actual.collectionOperation != expected.operation ||
            actual.pageNo != expected.pageNo ||
            actual.itemCount != expected.itemCount ||
            links.findJobLink(expected.jobId) != expected
        ) {
            invalid()
        }
        context.jobVerified = true
        verifyCurrent(context)
    }

    /**
     * 모든 job/notice 잠금과 저장을 마친 뒤 같은 transaction 안에서 마지막으로 검산한다.
     * @param context 초기 상위 잠금과 실제 job 검산을 마친 문맥이다. terminal 자기 전이는 이 계약에 포함하지 않는다.
     * @throws MateException 현재 상태·시간 거절 NRC015 또는 연결/TX 손상은 반드시 밖으로 전파해 전체 rollback한다.
     */
    fun verifyBeforeFinish(context: NaraRangeLockedWriteContext) {
        requireContext(context)
        if (context.mode != NaraRangeRunWriteMode.SOURCE) invalid()
        if (!context.jobVerified) invalid()
        verifyCurrent(context)
    }

    /**
     * terminal이 같은 TX에서 쓴 정확한 자기 변경만 허용하고 마지막 처리권을 확인한다.
     * @param context 최초 활성 owner와 상위 잠금을 검산한 같은 TX 문맥이다.
     * @param receipt 실제 저장한 불변 영수증이다. 자기 실제 성공 그룹 외 reset을 제외하지 않는다.
     * @throws MateException 기대하지 않은 상태·연결·reset·만료는 publication/영수증/사건까지 전체 rollback한다.
     */
    fun verifyAfterTerminal(
        context: NaraRangeLockedWriteContext,
        receipt: NaraRangeAttemptTerminal,
    ) {
        requireContext(context)
        val original = context.binding ?: invalid()
        val originalTarget = context.target ?: invalid()
        val originalRun = context.run ?: invalid()
        if (context.job != null ||
            context.ownership != receipt.ownership ||
            receipt.requestId != original.targetIdentity.requestId ||
            receipt.targetId != original.targetId
        ) {
            invalid()
        }
        val binding = attempts.findAttempt(original.attemptId) ?: invalid()
        val target = attempts.findTarget(original.targetId) ?: invalid()
        val run = links.findRunLink(receipt.ownership.runId) ?: invalid()
        val successful = receipt.outcome == NaraRangeTerminalOutcome.SUCCEEDED
        val withDetails = original.targetIdentity.collectionProfile == NaraRangeCollectionProfile.LIST_WITH_DETAILS
        val allListVerified =
            receipt.groups.size == original.targetIdentity.coveragePlan.expectedGroups.size &&
                receipt.groups.all { it.outcome == NaraRangeTerminalGroupOutcome.VERIFIED }
        val expectedList =
            if (successful ||
                (withDetails && allListVerified)
            ) {
                NaraCollectionRunOperationStatus.COMPLETED
            } else {
                NaraCollectionRunOperationStatus.FAILED
            }
        val validRunStatus =
            if (successful) {
                run.runStatus == NaraCollectionRunStatus.COMPLETED
            } else {
                run.runStatus == NaraCollectionRunStatus.FAILED ||
                    (withDetails && run.runStatus == NaraCollectionRunStatus.PARTIALLY_FAILED)
            }
        val reservation =
            if (receipt.targetStatus == NaraRangeTargetStatus.RETRY_WAIT) {
                NaraRangeReservationStatus.HELD
            } else {
                NaraRangeReservationStatus.RELEASED
            }
        if (binding != original ||
            target.identity != originalTarget.identity ||
            target.currentAttemptId != original.attemptId ||
            target.status != receipt.targetStatus ||
            !target.requestActive ||
            !attempts.hasReservationState(binding, reservation) ||
            !sameRunIdentity(run, originalRun) ||
            run.listStatus != expectedList ||
            !validRunStatus ||
            coverage.findPlan(run.runId) != original.targetIdentity.coveragePlan
        ) {
            invalid()
        }
        val ownSuccess =
            receipt.groups
                .filter { it.outcome == NaraRangeTerminalGroupOutcome.VERIFIED }
                .map { it.group }
                .toSet()
        // 자기 상태 변경은 실제 값과 대조했다. 원래 활성 조건의 처리권을 현재 시각·reset으로 다시 확인한다.
        if (NaraRangeWriteFencePolicy.rejection(
                binding,
                originalTarget,
                context.ownership,
                attempts.hasResetAfterClaim(binding, ownSuccess),
                true,
                clock.instant(),
            ) != null
        ) {
            fenced()
        }
    }

    /**
     * 실제 소진 조건으로 잠긴 후보를 대조하며 처리 token이나 claim을 새로 만들지 않는다.
     * @param context 후보 job 잠금 전에 확보한 동일 TX 상위 문맥이다.
     * @param actual 기존 findExhaustedRecoveryCandidateForUpdate가 반환한 실제 후보다.
     * @throws MateException 연결·현재 권한이 달라지면 앞선 저장도 전체 rollback한다.
     */
    fun verifyLockedJob(
        context: NaraRangeLockedWriteContext,
        actual: NaraSourcePayloadJobExhaustedCandidateResult,
    ) {
        requireContext(context)
        val expected = context.job ?: invalid()
        if (actual.jobId != expected.jobId ||
            actual.collectionRunId != expected.runId ||
            actual.payloadType != expected.payloadType ||
            actual.collectionOperation != expected.operation ||
            links.findJobLink(expected.jobId) != expected
        ) {
            invalid()
        }
        context.jobVerified = true
        verifyCurrent(context)
    }

    /** 초기 연결을 근거로 잠글 그룹을 선택하고 모든 대기 뒤 실제 연결과 시간을 다시 확인한다. */
    private fun begin(
        runId: Long?,
        job: NaraRangeJobWriteLink?,
        suppliedOwner: NaraRangeWriteOwnership?,
        purpose: NaraRangeWritePurpose,
        operation: NaraCollectionRunOperation = job?.operation ?: NaraCollectionRunOperation.BID_NOTICE_LIST,
        mode: NaraRangeRunWriteMode = NaraRangeRunWriteMode.SOURCE,
    ): NaraRangeLockedWriteContext {
        requireTransaction()
        val initial = runId?.let { links.findRunLink(it) ?: invalid() }
        if (initial?.attemptId == null) {
            if (suppliedOwner != null) fenced()
            if (initial?.reservedRunKey == true || initial?.targetId != null) invalid()
            return context(null, initial, job, null, null, operation, mode)
        }
        val targetId = initial.targetId ?: invalid()
        if (initial.listStatus == null) invalid()
        val before = attempts.findTarget(targetId) ?: invalid()
        reservations.lockGroups(before.identity.coveragePlan.expectedGroups)
        val target = attempts.lockTarget(targetId) ?: invalid()
        if (target.identity != before.identity) invalid()
        val binding = attempts.lockAttempt(initial.attemptId, targetId) ?: invalid()
        val claim = binding.claim ?: invalid()
        if (claim.runId != runId || binding.targetIdentity != target.identity) invalid()
        val status = operations.lockForPayloadIngestion(runId!!, operation)
        val current = links.findRunLink(runId) ?: invalid()
        if (!sameRunIdentity(current, initial) ||
            current.listStatus == null ||
            (operation == NaraCollectionRunOperation.BID_NOTICE_LIST && current.listStatus != status)
        ) {
            invalid()
        }
        val plan = binding.targetIdentity.coveragePlan
        if (coverage.findPlan(runId) != plan ||
            current.windowStart != plan.windowStart ||
            current.windowEnd != plan.windowEndExclusive.minusSeconds(1)
        ) {
            invalid()
        }
        if (job != null &&
            operation == NaraCollectionRunOperation.BID_NOTICE_LIST &&
            (
                job.payloadType != NaraSourcePayloadType.BID_NOTICE_LIST ||
                    job.operation != NaraCollectionRunOperation.BID_NOTICE_LIST ||
                    job.sourceOperation == null ||
                    job.queryType == null ||
                    plan.expectedGroups.none { it.sourceOperation == job.sourceOperation && it.queryType == job.queryType } ||
                    job.pageNo == null ||
                    job.pageNo !in 1..10_000
            )
        ) {
            invalid()
        }
        if (job != null && (job.operation != operation || job.payloadType.name != operation.name || job.sourcePayloadId == null)) invalid()
        val storedOwner = NaraRangeWriteOwnership(binding.attemptId, runId, claim.claimKey, claim.generation)
        val owner = if (purpose != NaraRangeWritePurpose.OWNED_WRITE && suppliedOwner == null) storedOwner else suppliedOwner
        if (NaraRangeWriteFencePolicy.rejection(
                binding,
                target,
                owner,
                attempts.hasResetAfterClaim(binding),
                NaraRangeOperationWritePolicy.permits(binding, operation, mode, status, current.listStatus, current.runStatus),
                clock.instant(),
            ) != null
        ) {
            fenced()
        }
        return context(storedOwner, current, job, binding, target, operation, mode)
    }

    /** 같은 TX 자체 변경도 놓치지 않도록 상위 잠금 아래 사실을 비잠금 재조회하고 마지막에 현재 시각을 판정한다. */
    private fun verifyCurrent(context: NaraRangeLockedWriteContext) {
        val currentRun = context.run?.let { links.findRunLink(it.runId) ?: invalid() }
        if (context.run != null && !sameRunIdentity(currentRun!!, context.run)) invalid()
        if (context.job?.let { links.findJobLink(it.jobId) != it } == true) invalid()
        val original = context.binding ?: return
        if (currentRun?.listStatus == null) invalid()
        val target = attempts.findTarget(original.targetId) ?: invalid()
        val binding = attempts.findAttempt(original.attemptId) ?: invalid()
        if (binding != original ||
            target != context.target ||
            coverage.findPlan(context.ownership!!.runId) != original.targetIdentity.coveragePlan
        ) {
            fenced()
        }
        if (NaraRangeWriteFencePolicy.rejection(
                binding,
                target,
                context.ownership,
                attempts.hasResetAfterClaim(binding),
                NaraRangeOperationWritePolicy.permits(
                    binding,
                    context.operation,
                    context.mode,
                    operations.lockForPayloadIngestion(currentRun.runId, context.operation),
                    currentRun.listStatus,
                    currentRun.runStatus,
                ),
                clock.instant(),
            ) != null
        ) {
            fenced()
        }
    }

    /** 대기 중 정상 종료는 처리권 거절이지 저장 손상이 아니다. identity 비교에서 가변 상태 두 개만 제외한다. */
    private fun sameRunIdentity(
        current: kr.co.mate.mate_api.application.port.out.bid.collectionrange.NaraRangeRunWriteLink,
        previous: kr.co.mate.mate_api.application.port.out.bid.collectionrange.NaraRangeRunWriteLink,
    ): Boolean = current.copy(listStatus = previous.listStatus, runStatus = previous.runStatus) == previous

    /** Spring의 null isolation metadata는 추측하지 않고 실제 JDBC RC/read-write와 함께 검사한다. */
    private fun requireTransaction() {
        if (!TransactionSynchronizationManager.isActualTransactionActive() ||
            !TransactionSynchronizationManager.isSynchronizationActive() ||
            TransactionSynchronizationManager.isCurrentTransactionReadOnly()
        ) {
            fail(NaraRangeCollectionErrorCode.INVALID_WRITE_TRANSACTION)
        }
        val mode = links.transactionMode()
        if (!mode.readCommitted || mode.readOnly || mode.autoCommit) fail(NaraRangeCollectionErrorCode.INVALID_WRITE_TRANSACTION)
    }

    /** suspend된 바깥 TX의 marker는 안쪽 synchronization 목록에 없으므로 다른 TX에서 수락하지 않는다. */
    private fun requireContext(context: NaraRangeLockedWriteContext) {
        requireTransaction()
        if (TransactionSynchronizationManager.getSynchronizations().none { it === context.marker }) {
            fail(NaraRangeCollectionErrorCode.INVALID_WRITE_TRANSACTION)
        }
    }

    /** 전역 thread-local 없이 Spring이 transaction별로 관리하는 작은 수명 marker만 등록한다. */
    private fun context(
        owner: NaraRangeWriteOwnership?,
        run: kr.co.mate.mate_api.application.port.out.bid.collectionrange.NaraRangeRunWriteLink?,
        job: NaraRangeJobWriteLink?,
        binding: kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeAttemptBinding?,
        target: kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeAttemptTargetState?,
        operation: NaraCollectionRunOperation,
        mode: NaraRangeRunWriteMode,
    ): NaraRangeLockedWriteContext {
        val marker = object : TransactionSynchronization {}
        TransactionSynchronizationManager.registerSynchronization(marker)
        return NaraRangeLockedWriteContext(owner, run, job, marker, binding, target, operation, mode)
    }

    private fun invalid(): Nothing = fail(NaraRangeCollectionErrorCode.INVALID_HISTORY)

    private fun fenced(): Nothing = fail(NaraRangeCollectionErrorCode.WRITE_FENCED)

    private fun fail(code: NaraRangeCollectionErrorCode): Nothing = throw MateException(code)
}

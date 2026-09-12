package kr.co.mate.mate_api.application.service.bid.collectionrange

import kr.co.mate.mate_api.application.port.input.bid.collectioncoverage.NaraCollectionCoverageGroupCommand
import kr.co.mate.mate_api.application.port.input.bid.collectioncoverage.NaraCollectionCoveragePlanCommand
import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangeAttemptClaimCommand
import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangeAttemptClaimUseCase
import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangeAttemptPreparationUseCase
import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangeAttemptPrepareCommand
import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangeAttemptResult
import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangeClaimBindingResult
import kr.co.mate.mate_api.application.port.input.bid.collectionrun.NaraCollectionRunCreateCommand
import kr.co.mate.mate_api.application.port.input.bid.collectionrun.NaraCollectionRunCreateUseCase
import kr.co.mate.mate_api.application.port.out.bid.collectionrange.NaraRangeAttemptPort
import kr.co.mate.mate_api.application.port.out.bid.collectionrange.NaraRangeReservationPort
import kr.co.mate.mate_api.application.port.out.bid.collectionrange.command.NaraRangeAttemptBindSaveCommand
import kr.co.mate.mate_api.application.port.out.bid.collectionrange.command.NaraRangeAttemptPrepareSaveCommand
import kr.co.mate.mate_api.application.port.out.bid.collectionrun.NaraCollectionRunPort
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeAttemptBinding
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeAttemptBindingPolicy
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeAttemptStatus
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeAttemptTargetState
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeTargetStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionMode
import kr.co.mate.mate_api.global.config.properties.NaraRangeCollectionProperties
import kr.co.mate.mate_api.global.exception.MateException
import kr.co.mate.mate_api.global.exception.NaraRangeCollectionErrorCode
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset

/** 서버 소유 대상의 최초 시도와 run 연결을 한 transaction에서 조합한다. 외부 호출이나 progress 읽기는 하지 않는다. */
@Service
@Transactional(isolation = Isolation.READ_COMMITTED)
class NaraRangeAttemptService(
    private val attempts: NaraRangeAttemptPort,
    private val reservations: NaraRangeReservationPort,
    private val runs: NaraCollectionRunCreateUseCase,
    private val runLocks: NaraCollectionRunPort,
    private val properties: NaraRangeCollectionProperties,
    private val clock: Clock,
) : NaraRangeAttemptPreparationUseCase,
    NaraRangeAttemptClaimUseCase {
    override fun prepare(command: NaraRangeAttemptPrepareCommand): NaraRangeAttemptResult {
        val target = lockedTarget(command.targetId)
        // 같은 준비의 복원은 비활성·설정 변경·기한 경과에도 identity를 바꾸지 않는다.
        target.currentAttemptId?.let { return result(existing(target, it), clock.instant()) }
        val asOf = clock.instant()
        requireNewClaimAllowed(target, asOf)
        val id = attempts.insertPrepared(NaraRangeAttemptPrepareSaveCommand(target.identity, asOf))
        return result(attempts.lockAttempt(id) ?: invalid(), asOf)
    }

    override fun claim(command: NaraRangeAttemptClaimCommand): NaraRangeAttemptResult {
        if (command.requestId <= 0 || command.attemptId <= 0 || command.dagRunId.isBlank() || command.dagRunId.length > 250) {
            throw MateException(NaraRangeCollectionErrorCode.INVALID_INPUT)
        }
        val target = lockedTarget(command.targetId)
        if (target.identity.requestId != command.requestId || target.currentAttemptId != command.attemptId) conflict()
        val binding = existing(target, command.attemptId)
        if (binding.dagRunId != command.dagRunId) conflict()
        // 이미 저장한 완전히 같은 claim 응답은 새 처리권 발급이 아니다. 시각이나 run을 갱신하지 않는다.
        binding.claim?.let {
            if (it.claimKey != command.claimKey) conflict()
            return result(binding, clock.instant())
        }
        if (!properties.enabled) throw MateException(NaraRangeCollectionErrorCode.DISABLED)
        // 기존 create의 advisory보다 group/target/attempt를 먼저 잡는다. 기다린 뒤 Clock을 읽는다.
        runLocks.lockCollectionRunKey(binding.collectionRunKey)
        attempts.requireUnusedRunKey(binding.collectionRunKey)
        val asOf = clock.instant()
        requireNewClaimAllowed(target, asOf)
        val plan = binding.targetIdentity.coveragePlan
        val watermarks = attempts.policyWatermarks(plan.expectedGroups)
        val created =
            runs.create(
                NaraCollectionRunCreateCommand(
                    binding.collectionRunKey,
                    NaraCollectionMode.BACKFILL,
                    plan.windowStart.atOffset(ZoneOffset.UTC),
                    plan.windowEndExclusive.minusSeconds(1).atOffset(ZoneOffset.UTC),
                    binding.targetIdentity.collectionProfile.expectedOperations(
                        plan.expectedGroups.map { it.sourceOperation.bidType }.toSet(),
                    ),
                    NaraCollectionCoveragePlanCommand(
                        1,
                        plan.windowStart.atOffset(ZoneOffset.UTC),
                        plan.windowEndExclusive.atOffset(ZoneOffset.UTC),
                        plan.pageSize,
                        plan.expectedGroups.map { NaraCollectionCoverageGroupCommand(it.sourceOperation, it.queryType) },
                    ),
                ),
            )
        // 선점된 같은 key/plan run도 처음에는 입양하지 않는다. 정상 유실 복원은 위의 기존 binding 분기다.
        if (created.duplicate) invalid()
        attempts.bindFirstClaim(
            NaraRangeAttemptBindSaveCommand(
                target.identity.targetId,
                binding.attemptId,
                created.collectionRunId,
                command.claimKey,
                asOf,
                asOf.plusSeconds(properties.leaseSeconds.toLong()),
                asOf.plusSeconds(properties.processingTimeoutSeconds.toLong()),
                watermarks,
            ),
        )
        return result(attempts.lockAttempt(binding.attemptId) ?: invalid(), asOf)
    }

    /** 사전 identity로 그룹만 선택한 후 group→target 순서로 잠그고 모든 불변 입력을 다시 대조한다. */
    private fun lockedTarget(targetId: Long): NaraRangeAttemptTargetState {
        if (targetId <= 0) throw MateException(NaraRangeCollectionErrorCode.INVALID_INPUT)
        val before = attempts.findTarget(targetId) ?: throw MateException(NaraRangeCollectionErrorCode.NOT_FOUND)
        reservations.lockGroups(before.identity.coveragePlan.expectedGroups)
        val after = attempts.lockTarget(targetId) ?: invalid()
        if (before.identity != after.identity || !after.allGroupsHeld || !after.requestActive) invalid()
        return after
    }

    /** target가 가리키는 시도만 잠그며 서로 다른 target의 binding을 조회·입양하지 않는다. */
    private fun existing(
        target: NaraRangeAttemptTargetState,
        attemptId: Long,
    ): NaraRangeAttemptBinding {
        val binding = attempts.lockAttempt(attemptId) ?: invalid()
        if (binding.targetIdentity != target.identity ||
            (binding.status == NaraRangeAttemptStatus.PREPARED && target.status != NaraRangeTargetStatus.QUEUED) ||
            (binding.status == NaraRangeAttemptStatus.CLAIMED && target.status != NaraRangeTargetStatus.RUNNING) ||
            (binding.claim != null && binding.claim.resetWatermarks.keys != target.identity.coveragePlan.expectedGroups)
        ) {
            invalid()
        }
        return binding
    }

    /** 최초 준비/연결만 활성 설정과 고정 queue 마감으로 제한한다. 만료를 자동 해제하거나 새 시도로 치환하지 않는다. */
    private fun requireNewClaimAllowed(
        target: NaraRangeAttemptTargetState,
        asOf: Instant,
    ) {
        if (!properties.enabled) throw MateException(NaraRangeCollectionErrorCode.DISABLED)
        if (target.status != NaraRangeTargetStatus.QUEUED) invalid()
        if (asOf >= target.identity.queueDeadlineAt) throw MateException(NaraRangeCollectionErrorCode.QUEUE_DEADLINE_EXCEEDED)
    }

    /** 고정 binding의 시각은 그대로 반환하고 현재의 시각 유효성만 별도 계산한다. */
    private fun result(
        binding: NaraRangeAttemptBinding,
        asOf: Instant,
    ): NaraRangeAttemptResult =
        NaraRangeAttemptResult(
            binding.targetIdentity.requestId,
            binding.targetId,
            binding.attemptId,
            binding.attemptNumber,
            binding.dagRunId,
            binding.targetIdentity.coveragePlan,
            binding.status,
            binding.claim?.runId,
            binding.preparedAt,
            binding.targetIdentity.queueDeadlineAt,
            binding.claim?.let {
                NaraRangeClaimBindingResult(it.claimKey, it.generation, it.claimedAt, it.leaseExpiresAt, it.processingDeadlineAt)
            },
            NaraRangeAttemptBindingPolicy.validity(binding, asOf),
            asOf,
            binding.leaseRenewal?.currentLeaseExpiresAt,
            binding.targetIdentity.collectionProfile,
        )

    private fun invalid(): Nothing = throw MateException(NaraRangeCollectionErrorCode.INVALID_HISTORY)

    private fun conflict(): Nothing = throw MateException(NaraRangeCollectionErrorCode.CLAIM_CONFLICT)
}

package kr.co.mate.mate_api.application.service.bid.collectionrange

import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangeLeaseRenewalCommand
import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangeLeaseRenewalResult
import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangeLeaseRenewalUseCase
import kr.co.mate.mate_api.application.port.out.bid.collectionrange.NaraRangeAttemptPort
import kr.co.mate.mate_api.application.port.out.bid.collectionrange.NaraRangeReservationPort
import kr.co.mate.mate_api.application.port.out.bid.collectionrange.command.NaraRangeLeaseRenewSaveCommand
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeAttemptBinding
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeAttemptStatus
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeAttemptTargetState
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeLeaseCurrentValidity
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeLeaseRenewalPolicy
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeRenewalRequestKind
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeTargetStatus
import kr.co.mate.mate_api.global.config.properties.NaraRangeCollectionProperties
import kr.co.mate.mate_api.global.exception.MateException
import kr.co.mate.mate_api.global.exception.NaraRangeCollectionErrorCode
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.Instant

/** 고정 identity를 먼저 확인해 마지막 응답 복원과 새 lease 쓰기의 자격 검사를 분리한다. */
@Service
@Transactional(isolation = Isolation.READ_COMMITTED)
class NaraRangeLeaseRenewalService(
    private val attempts: NaraRangeAttemptPort,
    private val reservations: NaraRangeReservationPort,
    private val properties: NaraRangeCollectionProperties,
    private val clock: Clock,
) : NaraRangeLeaseRenewalUseCase {
    override fun renew(command: NaraRangeLeaseRenewalCommand): NaraRangeLeaseRenewalResult {
        validate(command)
        val target = lockedIdentity(command.targetId)
        val binding = attempts.lockAttempt(command.attemptId, command.targetId) ?: conflict()
        val claim = binding.claim ?: conflict()
        if (binding.targetIdentity != target.identity) invalid()
        if (binding.status != NaraRangeAttemptStatus.CLAIMED ||
            command.requestId != binding.targetIdentity.requestId ||
            command.dagRunId != binding.dagRunId ||
            command.claimKey != claim.claimKey ||
            command.generation != claim.generation
        ) {
            conflict()
        }
        val state = binding.leaseRenewal ?: invalid()
        val kind = NaraRangeLeaseRenewalPolicy.classify(state, command.renewalSequence, command.renewalKey)
        if (kind == NaraRangeRenewalRequestKind.CONFLICT) renewalConflict()
        val asOf = clock.instant()
        val active =
            target.currentAttemptId == binding.attemptId &&
                target.requestActive &&
                target.status == NaraRangeTargetStatus.RUNNING &&
                target.allGroupsHeld
        val reset = attempts.hasResetAfterClaim(binding)
        val validity = NaraRangeLeaseRenewalPolicy.validity(binding, active, reset, asOf)
        // 마지막 완전 동일 요청은 수락 이력만 반환한다. 만료·해제·reset 뒤에도 새 시간을 만들지 않는다.
        if (kind == NaraRangeRenewalRequestKind.REPLAY) return result(binding, true, validity, asOf)
        if (!properties.enabled) throw MateException(NaraRangeCollectionErrorCode.DISABLED)
        if (validity != NaraRangeLeaseCurrentValidity.VALID) throw MateException(NaraRangeCollectionErrorCode.LEASE_NOT_RENEWABLE)
        val expiry = NaraRangeLeaseRenewalPolicy.nextExpiry(state, claim.processingDeadlineAt, asOf, properties.leaseSeconds)
        // group/target/attempt 잠금 아래 마지막 순서와 lease를 다시 비교해 다음 한 개만 저장한다.
        attempts.renewLease(
            NaraRangeLeaseRenewSaveCommand(
                binding.attemptId,
                claim.claimKey,
                claim.generation,
                state.sequence,
                state.currentLeaseExpiresAt,
                command.renewalSequence,
                command.renewalKey,
                asOf,
                expiry,
            ),
        )
        val saved = attempts.lockAttempt(binding.attemptId, command.targetId) ?: invalid()
        return result(saved, false, NaraRangeLeaseRenewalPolicy.validity(saved, active, reset, asOf), asOf)
    }

    /** 입력 오류를 잠금 전에 거절한다. 서버는 임의의 다음 순서나 key를 생성하지 않는다. */
    private fun validate(command: NaraRangeLeaseRenewalCommand) {
        if (command.requestId <= 0 ||
            command.targetId <= 0 ||
            command.attemptId <= 0 ||
            command.generation <= 0 ||
            command.renewalSequence <= 0 ||
            command.dagRunId.isBlank() ||
            command.dagRunId.length > 250
        ) {
            throw MateException(NaraRangeCollectionErrorCode.INVALID_INPUT)
        }
    }

    /** 현재 비활성을 이유로 고정 identity 조회를 거절하지 않는다. 새 쓰기 자격은 replay 분기 뒤에서 확인한다. */
    private fun lockedIdentity(targetId: Long): NaraRangeAttemptTargetState {
        val before = attempts.findTarget(targetId) ?: throw MateException(NaraRangeCollectionErrorCode.NOT_FOUND)
        reservations.lockGroups(before.identity.coveragePlan.expectedGroups)
        val after = attempts.lockTarget(targetId) ?: invalid()
        if (before.identity != after.identity) invalid()
        return after
    }

    /** 마지막 저장값만 복원한다. 더 오래된 sequence의 grantedAt이나 기한은 현재 값으로 추정하지 않는다. */
    private fun result(
        binding: NaraRangeAttemptBinding,
        replay: Boolean,
        validity: NaraRangeLeaseCurrentValidity,
        asOf: Instant,
    ): NaraRangeLeaseRenewalResult {
        val claim = binding.claim ?: invalid()
        val state = binding.leaseRenewal ?: invalid()
        return NaraRangeLeaseRenewalResult(
            binding.attemptId,
            claim.generation,
            state.sequence,
            state.lastKey ?: invalid(),
            state.lastRenewedAt ?: invalid(),
            state.currentLeaseExpiresAt,
            replay,
            state.currentLeaseExpiresAt,
            validity,
            asOf,
        )
    }

    private fun invalid(): Nothing = throw MateException(NaraRangeCollectionErrorCode.INVALID_HISTORY)

    private fun conflict(): Nothing = throw MateException(NaraRangeCollectionErrorCode.CLAIM_CONFLICT)

    private fun renewalConflict(): Nothing = throw MateException(NaraRangeCollectionErrorCode.RENEWAL_CONFLICT)
}

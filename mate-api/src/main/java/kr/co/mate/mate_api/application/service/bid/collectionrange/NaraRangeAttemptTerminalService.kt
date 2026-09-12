package kr.co.mate.mate_api.application.service.bid.collectionrange

import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangeAttemptTerminalCommand
import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangeAttemptTerminalResult
import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangeAttemptTerminalUseCase
import kr.co.mate.mate_api.application.port.out.bid.collectionrange.NaraRangeAttemptPort
import kr.co.mate.mate_api.application.port.out.bid.collectionrange.NaraRangeAttemptTerminalPort
import kr.co.mate.mate_api.application.port.out.bid.collectionrange.NaraRangeDetailReadPort
import kr.co.mate.mate_api.application.port.out.bid.collectionrange.NaraRangeReservationPort
import kr.co.mate.mate_api.application.port.out.bid.collectionrun.command.NaraCollectionRunOperationCompleteSaveCommand
import kr.co.mate.mate_api.application.port.out.bid.collectionrun.command.NaraCollectionRunOperationFailureSaveCommand
import kr.co.mate.mate_api.application.service.bid.collectioncoverage.NaraCollectionCoverageService
import kr.co.mate.mate_api.application.service.bid.collectionrun.NaraCollectionRunOperationPublicationCoordinator
import kr.co.mate.mate_api.domain.bid.collectioncoverage.NaraCollectionCoverageCheck
import kr.co.mate.mate_api.domain.bid.collectioncoverage.NaraCollectionCoverageGroup
import kr.co.mate.mate_api.domain.bid.collectioncoverage.NaraCoverageInterval
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeAttemptBinding
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeAttemptTerminal
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeCollectionProfile
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeFailureDecision
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeFailurePolicy
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeFinalFailureKind
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangePolicyEvent
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangePolicyEventType
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangePolicyRejection
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeTargetStatus
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeTerminalGroupOutcome
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeTerminalGroupResult
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeTerminalOutcome
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperation
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperationStatus
import kr.co.mate.mate_api.global.exception.MateException
import kr.co.mate.mate_api.global.exception.NaraRangeCollectionErrorCode
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import java.time.temporal.ChronoUnit

/** 원래 처리권의 한 번짜리 종료와 publication·정책 이력·예약 상태를 실제 RC transaction에 묶는다. */
@Service
class NaraRangeAttemptTerminalService(
    private val attempts: NaraRangeAttemptPort,
    private val reservations: NaraRangeReservationPort,
    private val terminals: NaraRangeAttemptTerminalPort,
    private val fence: NaraRangeWriteFenceService,
    private val coverage: NaraCollectionCoverageService,
    private val publication: NaraCollectionRunOperationPublicationCoordinator,
    private val clock: Clock,
    private val details: NaraRangeDetailReadPort,
) : NaraRangeAttemptTerminalUseCase {
    @Transactional(isolation = Isolation.READ_COMMITTED)
    override fun terminate(command: NaraRangeAttemptTerminalCommand): NaraRangeAttemptTerminalResult {
        validate(command)
        // 그룹 선택은 비잠금 identity로만 한다. 잠금 뒤 현재 불변 연결과 owner를 다시 대조한다.
        val before = attempts.findAttempt(command.ownership.attemptId) ?: fail(NaraRangeCollectionErrorCode.NOT_FOUND)
        if (before.targetId != command.targetId || before.targetIdentity.requestId != command.requestId) conflict()
        reservations.lockGroups(before.targetIdentity.coveragePlan.expectedGroups)
        val target = attempts.lockTarget(command.targetId) ?: invalid()
        val binding = attempts.lockAttempt(before.attemptId, command.targetId) ?: invalid()
        val claim = binding.claim ?: conflict()
        if (binding.targetIdentity != before.targetIdentity || binding.targetIdentity != target.identity) invalid()
        if (claim.runId != command.ownership.runId ||
            claim.claimKey != command.ownership.claimKey ||
            claim.generation != command.ownership.generation
        ) {
            conflict()
        }
        if (command.failedGroups.any { it.group !in binding.targetIdentity.coveragePlan.expectedGroups }) conflict()
        // 이미 수락한 보고의 복원은 현재 lease·예약보다 먼저 처리하며 공개 반영을 다시 호출하지 않는다.
        terminals.findReceipt(binding.attemptId)?.let { stored ->
            if (stored.requestId != command.requestId ||
                stored.targetId != command.targetId ||
                stored.ownership != command.ownership ||
                stored.outcome != command.outcome ||
                stored.failedGroups.toSet() != command.failedGroups.toSet()
            ) {
                conflict()
            }
            return NaraRangeAttemptTerminalResult(stored, true)
        }
        val withDetails = binding.targetIdentity.collectionProfile == NaraRangeCollectionProfile.LIST_WITH_DETAILS
        val context =
            if (withDetails) {
                fence.beginForAttemptEnd(
                    claim.runId,
                    command.ownership,
                )
            } else {
                fence.beginForRun(claim.runId, command.ownership)
            }
        val at = clock.instant().truncatedTo(ChronoUnit.MICROS)
        validateReportedFailures(command)
        // 기존 완료/실패 저장 안에서 전체 또는 부분 인증과 공고 공개 반영을 함께 확정한다.
        if (withDetails) {
            finishDetails(command, binding, at)
        } else if (command.outcome == NaraRangeTerminalOutcome.SUCCEEDED) {
            publication.completeAndProject(
                NaraCollectionRunOperationCompleteSaveCommand(
                    claim.runId,
                    NaraCollectionRunOperation.BID_NOTICE_LIST,
                    at.atOffset(ZoneOffset.UTC),
                ),
            )
        } else {
            publication.failAndProject(
                NaraCollectionRunOperationFailureSaveCommand(
                    claim.runId,
                    NaraCollectionRunOperation.BID_NOTICE_LIST,
                    "RANGE_ATTEMPT_FAILED",
                    "범위 수집 작업의 최종 보고를 수락했습니다.",
                    at.atOffset(ZoneOffset.UTC),
                ),
            )
        }
        val verified = terminals.verifiedGroups(claim.runId)
        val plan = binding.targetIdentity.coveragePlan
        if (!plan.expectedGroups.containsAll(verified)) invalid()
        if (command.outcome == NaraRangeTerminalOutcome.SUCCEEDED && verified != plan.expectedGroups) invalid()
        if (!withDetails && command.outcome == NaraRangeTerminalOutcome.FAILED && verified == plan.expectedGroups) conflict()
        val outcomes = groupOutcomes(command, binding, verified)
        val events = newEvents(binding, outcomes, at)
        val history = terminals.policyHistory(plan)
        if (history.size + events.size > NaraRangeFailurePolicy.MAX_EVENTS) fail(NaraRangeCollectionErrorCode.LIMIT_EXCEEDED)
        val groups = summaries(binding, outcomes, history + events, at)
        val status =
            when {
                command.outcome == NaraRangeTerminalOutcome.SUCCEEDED -> NaraRangeTargetStatus.SUCCEEDED
                withDetails -> NaraRangeTargetStatus.NEEDS_REVIEW
                groups.any { it.outcome == NaraRangeTerminalGroupOutcome.UNCONFIRMED || it.maxConsecutiveFailureCount >= 4 } ->
                    NaraRangeTargetStatus.NEEDS_REVIEW
                else -> NaraRangeTargetStatus.RETRY_WAIT
            }
        terminals.saveEvents(events)
        terminals.saveTargetTransition(binding, status)
        val receipt =
            terminals.saveReceipt(
                NaraRangeAttemptTerminal(
                    command.requestId,
                    command.targetId,
                    command.ownership,
                    command.outcome,
                    command.failedGroups.sortedWith(compareBy({ it.group.sourceOperation.name }, { it.group.queryType.name })),
                    at,
                    status,
                    groups,
                ),
            )
        // 모든 SQL과 잠금 대기 뒤 동일 처리권을 검산한다. 여기서 거절하면 앞선 상태·알림·영수증도 취소된다.
        fence.verifyAfterTerminal(context, receipt)
        return NaraRangeAttemptTerminalResult(receipt, false)
    }

    /** 목록 인증은 보존하고 실패 시 남은 상세를 유한 종료한다. 실제 모든 단계가 정상 종료한 경우만 전체 성공을 수락한다. */
    private fun finishDetails(
        command: NaraRangeAttemptTerminalCommand,
        binding: NaraRangeAttemptBinding,
        at: Instant,
    ) {
        val runId = command.ownership.runId
        val expected =
            binding.targetIdentity.collectionProfile.expectedOperations(
                binding.targetIdentity.coveragePlan.expectedGroups
                    .map { it.sourceOperation.bidType }
                    .toSet(),
            )
        val states = details.operations(runId)
        if (states.size != expected.size || states.map { it.operation }.toSet() != expected.toSet()) invalid()
        if (command.outcome == NaraRangeTerminalOutcome.SUCCEEDED) {
            if (states.any { it.status != NaraCollectionRunOperationStatus.COMPLETED }) conflict()
            return
        }
        if (states.all { it.status == NaraCollectionRunOperationStatus.COMPLETED }) conflict()
        // LIST 실패의 일반 후속 중단에 포함되지 않는 독립 BID_RESULT도 이 attempt의 남은 작업으로 함께 닫는다.
        expected
            .filter { operation ->
                states.single { it.operation == operation }.status in
                    setOf(NaraCollectionRunOperationStatus.PENDING, NaraCollectionRunOperationStatus.RUNNING)
            }.forEach { operation ->
                publication.failAndProject(
                    NaraCollectionRunOperationFailureSaveCommand(
                        runId,
                        operation,
                        "RANGE_ATTEMPT_FAILED",
                        "범위 수집의 종료 보고에 따라 남은 작업을 종료했습니다.",
                        at.atOffset(ZoneOffset.UTC),
                    ),
                )
            }
        if (details.operations(runId).any {
                it.status in
                    setOf(NaraCollectionRunOperationStatus.PENDING, NaraCollectionRunOperationStatus.RUNNING)
            }
        ) {
            invalid()
        }
    }

    /** 보고 수·중복·양수 identity를 transport 밖에서도 검산한다. */
    private fun validate(command: NaraRangeAttemptTerminalCommand) {
        if (command.requestId <= 0 ||
            command.targetId <= 0 ||
            command.ownership.attemptId <= 0 ||
            command.ownership.runId <= 0 ||
            command.ownership.generation <= 0 ||
            command.failedGroups.size > 6 ||
            command.failedGroups
                .map { it.group }
                .toSet()
                .size != command.failedGroups.size ||
            (command.outcome == NaraRangeTerminalOutcome.SUCCEEDED && command.failedGroups.isNotEmpty())
        ) {
            fail(NaraRangeCollectionErrorCode.INVALID_INPUT)
        }
    }

    /** 원천 오류 응답이나 단순 대기를 정규화 최종 실패로 승격하지 않는다. 실제 성공과 상충하는 실패 보고도 거절한다. */
    private fun validateReportedFailures(command: NaraRangeAttemptTerminalCommand) {
        if (command.failedGroups.isEmpty()) return
        val assessment = coverage.assess(command.ownership.runId)
        val terminalFailures = terminals.terminalFailureGroups(command.ownership.runId)
        for (report in command.failedGroups) {
            val state =
                assessment.groups.singleOrNull {
                    it.sourceOperation == report.group.sourceOperation && it.queryType == report.group.queryType
                } ?: invalid()
            if (state.queryProof == NaraCollectionCoverageCheck.COMPLETE &&
                state.normalization == NaraCollectionCoverageCheck.COMPLETE
            ) {
                conflict()
            }
            if (report.failureKind == NaraRangeFinalFailureKind.NORMALIZATION_FAILED &&
                (
                    state.queryProof != NaraCollectionCoverageCheck.COMPLETE ||
                        state.normalization != NaraCollectionCoverageCheck.INVALID ||
                        report.group !in terminalFailures
                )
            ) {
                conflict()
            }
        }
    }

    /** 실제 인증을 우선 보존하고 명시 최종 보고도 없는 그룹은 실패 가산 없이 미확인으로 남긴다. */
    private fun groupOutcomes(
        command: NaraRangeAttemptTerminalCommand,
        binding: NaraRangeAttemptBinding,
        verified: Set<NaraCollectionCoverageGroup>,
    ): Map<NaraCollectionCoverageGroup, NaraRangeTerminalGroupOutcome> {
        val reports = command.failedGroups.associate { it.group to it.failureKind }
        return binding.targetIdentity.coveragePlan.expectedGroups
            .sortedWith(compareBy({ it.sourceOperation.name }, { it.queryType.name }))
            .associateWith { group ->
                when {
                    group in verified -> NaraRangeTerminalGroupOutcome.VERIFIED
                    reports[group] == NaraRangeFinalFailureKind.SOURCE_RETRIES_EXHAUSTED -> NaraRangeTerminalGroupOutcome.SOURCE_FAILED
                    reports[group] == NaraRangeFinalFailureKind.NORMALIZATION_FAILED -> NaraRangeTerminalGroupOutcome.NORMALIZATION_FAILED
                    else -> NaraRangeTerminalGroupOutcome.UNCONFIRMED
                }
            }
    }

    /** 같은 group 잠금에서 얻은 다음 순서로 실제 성공/실패만 한 사건씩 만든다. */
    private fun newEvents(
        binding: NaraRangeAttemptBinding,
        outcomes: Map<NaraCollectionCoverageGroup, NaraRangeTerminalGroupOutcome>,
        at: Instant,
    ): List<NaraRangePolicyEvent> {
        val plan = binding.targetIdentity.coveragePlan
        val sequences = attempts.policyWatermarks(plan.expectedGroups)
        return outcomes.mapNotNull { (group, outcome) ->
            if (outcome == NaraRangeTerminalGroupOutcome.UNCONFIRMED) return@mapNotNull null
            val sequence = sequences[group] ?: invalid()
            if (sequence == Long.MAX_VALUE) invalid()
            val success = outcome == NaraRangeTerminalGroupOutcome.VERIFIED
            NaraRangePolicyEvent(
                "range-terminal:${binding.attemptId}:${group.sourceOperation.name}:${group.queryType.name}",
                sequence + 1,
                group,
                NaraCoverageInterval(plan.windowStart, plan.windowEndExclusive),
                if (success) NaraRangePolicyEventType.VERIFIED_SUCCESS else NaraRangePolicyEventType.FAILED,
                at,
                binding.attemptId,
                if (success) "${binding.claim!!.runId}:${group.sourceOperation.name}:${group.queryType.name}" else null,
            )
        }
    }

    /** 기존 실제 구간 정책을 그대로 사용하고 고정 window 전체 재시도에 필요한 최댓값만 영수증에 요약한다. */
    private fun summaries(
        binding: NaraRangeAttemptBinding,
        outcomes: Map<NaraCollectionCoverageGroup, NaraRangeTerminalGroupOutcome>,
        events: List<NaraRangePolicyEvent>,
        at: Instant,
    ): List<NaraRangeTerminalGroupResult> {
        val plan = binding.targetIdentity.coveragePlan
        return outcomes.map { (group, outcome) ->
            val decision =
                NaraRangeFailurePolicy.evaluate(
                    group,
                    NaraCoverageInterval(plan.windowStart, plan.windowEndExclusive),
                    events,
                    at,
                )
            if (decision is NaraRangeFailureDecision.Rejected) {
                if (decision.reason == NaraRangePolicyRejection.LIMIT_EXCEEDED) fail(NaraRangeCollectionErrorCode.LIMIT_EXCEEDED)
                invalid()
            }
            val segments = (decision as NaraRangeFailureDecision.Evaluated).segments
            val count = segments.maxOf { it.failureCount }
            val next =
                if (count >= 4 || outcome == NaraRangeTerminalGroupOutcome.UNCONFIRMED) {
                    null
                } else {
                    segments.mapNotNull { it.nextEligibleAt }.maxOrNull()
                }
            NaraRangeTerminalGroupResult(group, outcome, count, next)
        }
    }

    private fun conflict(): Nothing = fail(NaraRangeCollectionErrorCode.CLAIM_CONFLICT)

    private fun invalid(): Nothing = fail(NaraRangeCollectionErrorCode.INVALID_HISTORY)

    private fun fail(code: NaraRangeCollectionErrorCode): Nothing = throw MateException(code)
}

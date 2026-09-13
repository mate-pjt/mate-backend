package kr.co.mate.mate_api.application.service.bid.collectionrange

import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangeCollectionCreateUseCase
import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangeCreateCommand
import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangeRequestResult
import kr.co.mate.mate_api.application.port.out.bid.collectioncoverage.NaraCoverageManagedScopePort
import kr.co.mate.mate_api.application.port.out.bid.collectioncoverage.NaraCoverageScopeOrigin
import kr.co.mate.mate_api.application.port.out.bid.collectionrange.NaraRangePlanningSnapshotPort
import kr.co.mate.mate_api.application.port.out.bid.collectionrange.NaraRangeRequestLookupPort
import kr.co.mate.mate_api.application.port.out.bid.collectionrange.NaraRangeReservationPort
import kr.co.mate.mate_api.application.port.out.bid.collectionrange.NaraRangeStoredRequest
import kr.co.mate.mate_api.application.port.out.bid.collectionrange.command.NaraRangeRequestSaveCommand
import kr.co.mate.mate_api.application.port.out.bid.collectionrun.ManualCollectionAvailabilityPort
import kr.co.mate.mate_api.domain.bid.collectioncoverage.NaraCoverageInterval
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeAdmissionPolicy
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeRequestMode
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeRequestPlanner
import kr.co.mate.mate_api.global.config.properties.NaraRangeCollectionProperties
import kr.co.mate.mate_api.global.exception.MateException
import kr.co.mate.mate_api.global.exception.NaraRangeCollectionErrorCode
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.Instant

/** 접수·예약·관리범위를 원자적으로 저장한다. 잠금 전 snapshot을 접수 판단에 재사용하지 않는다. */
@Service
class NaraRangeCollectionRequestService(
    private val reservations: NaraRangeReservationPort,
    private val lookup: NaraRangeRequestLookupPort,
    private val snapshots: NaraRangePlanningSnapshotPort,
    private val scopes: NaraCoverageManagedScopePort,
    private val properties: NaraRangeCollectionProperties,
    private val clock: Clock,
    private val availability: ManualCollectionAvailabilityPort,
) : NaraRangeCollectionCreateUseCase {
    @Transactional(isolation = Isolation.READ_COMMITTED)
    override fun create(command: NaraRangeCreateCommand): NaraRangeRequestResult {
        // 비활성 환경은 기존 요청 복원에도 DB를 읽지 않도록 접수의 첫 경계에서 거절한다.
        availability.requireAvailable()
        validateBody(command)
        val reason = command.reason.trim()
        val hash =
            NaraRangeRequestPlanner.bodyFingerprint(
                command.selection,
                command.mode,
                command.pageSize,
                reason,
                command.forceConfirmed,
            )
        // 기존 요청 복원은 기능 비활성·preview 만료·현재 예약·quota보다 우선한다.
        lookup.findByKey(command.requestKey)?.let { return sameBody(it, hash) }
        if (!properties.enabled) throw MateException(NaraRangeCollectionErrorCode.DISABLED)
        reservations.lockActor(command.actor)
        lookup.findByKey(command.requestKey)?.let { return sameBody(it, hash) }
        // 모든 그룹 잠금 뒤 새 시각과 현재 DB 자료를 읽어 오래된 대기 전 계획으로 예약하지 않는다.
        reservations.lockGroups(command.selection.expectedGroups)
        // 다른 actor가 같은 키로 먼저 커밋했으면 현재 예약·TTL·quota보다 최초 결과 복원이 우선한다.
        lookup.findByKey(command.requestKey)?.let { return sameBody(it, hash) }
        val acceptedAt = clock.instant()
        checkQuota(command.actor, acceptedAt)
        if (!NaraRangeRequestPlanner.validSelection(
                command.selection,
                command.pageSize,
                acceptedAt,
            )
        ) {
            throw MateException(NaraRangeCollectionErrorCode.INVALID_INPUT)
        }
        if (command.preview.previewedAt > acceptedAt || command.preview.previewedAt < acceptedAt.minusSeconds(120)) {
            throw MateException(NaraRangeCollectionErrorCode.PREVIEW_EXPIRED)
        }
        if (command.forceConfirmed !=
            (command.mode == NaraRangeRequestMode.FORCE)
        ) {
            throw MateException(NaraRangeCollectionErrorCode.STALE_PLAN)
        }
        val plan =
            NaraRangeRequestPlanner
                .plan(
                    command.selection,
                    command.mode,
                    command.pageSize,
                    snapshots.read(command.selection, acceptedAt),
                    acceptedAt,
                ).requireRangePlan()
        if (plan.stateFingerprint != command.preview.stateFingerprint) throw MateException(NaraRangeCollectionErrorCode.STALE_PLAN)
        if (plan.targets.isEmpty() && !plan.noAction) throw MateException(NaraRangeCollectionErrorCode.NO_EXECUTABLE_TARGETS)
        // global key insert 승자만 실제 구간·예약·관리 범위를 남긴다. 다른 actor의 같은 키도 본문을 대조한다.
        val id =
            reservations.insertRequest(
                NaraRangeRequestSaveCommand(command.requestKey, hash, command.actor, reason, command.forceConfirmed, plan, acceptedAt),
            )
                ?: return sameBody(
                    lookup.findByKey(command.requestKey) ?: throw MateException(NaraRangeCollectionErrorCode.INVALID_HISTORY),
                    hash,
                )
        reservations.savePlan(id, plan, acceptedAt.plusSeconds(properties.queueDeadlineDays * 86400L))
        scopes.registerManagedScope(
            NaraCoverageScopeOrigin.BACKFILL_REQUEST,
            id.toString(),
            NaraCoverageInterval(command.selection.windowStart, command.selection.windowEndExclusive),
            command.selection.expectedGroups,
            acceptedAt,
        )
        return lookup.findById(id)?.result ?: throw MateException(NaraRangeCollectionErrorCode.INVALID_HISTORY)
    }

    /** TTL/미래 여부와 분리한 업무 본문 형식 검사다. 기존 요청의 복원을 현재 상태로 거절하지 않는다. */
    private fun validateBody(command: NaraRangeCreateCommand) {
        if (!requestKeyPattern.matches(command.requestKey) ||
            command.reason.length !in 1..500 ||
            command.reason.isBlank() ||
            command.actor.length !in 1..200 ||
            command.actor.isBlank() ||
            !NaraRangeRequestPlanner.validSelection(command.selection, command.pageSize, Instant.MAX) ||
            !command.selection.collectionProfile.permits(command.mode)
        ) {
            throw MateException(NaraRangeCollectionErrorCode.INVALID_INPUT)
        }
    }

    /** 같은 키는 사유·모드·페이지 크기·선택·FORCE 확인이 모두 같은 경우에만 최초 결과를 재사용한다. */
    private fun sameBody(
        stored: NaraRangeStoredRequest,
        hash: String,
    ): NaraRangeRequestResult {
        if (stored.bodyFingerprint != hash) throw MateException(NaraRangeCollectionErrorCode.REQUEST_KEY_CONFLICT)
        return stored.result
    }

    /** 잠금 경계의 현재 시각으로 최근 접수 수를 다시 읽고 실제 주체별 두 한도를 검사한다. */
    private fun checkQuota(
        actor: String,
        asOf: Instant,
    ) {
        val counts = reservations.countAdmission(actor, asOf)
        if (!NaraRangeAdmissionPolicy.permits(
                counts.recentRequests,
                counts.activeRequests,
                properties.maxRequestsPerMinute,
                properties.maxActiveRequestsPerActor,
            )
        ) {
            throw MateException(NaraRangeCollectionErrorCode.RATE_LIMITED)
        }
    }

    private val requestKeyPattern = Regex("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}")
}

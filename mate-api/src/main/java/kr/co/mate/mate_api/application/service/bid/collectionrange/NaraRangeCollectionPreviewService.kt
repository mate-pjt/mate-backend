package kr.co.mate.mate_api.application.service.bid.collectionrange

import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangeCollectionPreviewUseCase
import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangePreviewCommand
import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangePreviewResult
import kr.co.mate.mate_api.application.port.out.bid.collectionrange.NaraRangePlanningSnapshotPort
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangePlanningDecision
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangePlanningRejection
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeRequestPlan
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeRequestPlanner
import kr.co.mate.mate_api.global.config.properties.NaraRangeCollectionProperties
import kr.co.mate.mate_api.global.exception.MateException
import kr.co.mate.mate_api.global.exception.NaraRangeCollectionErrorCode
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

/** 입력을 먼저 검증하고 일관된 읽기 snapshot으로 실행 없는 확인 계획을 만든다. */
@Service
class NaraRangeCollectionPreviewService(
    private val snapshots: NaraRangePlanningSnapshotPort,
    private val properties: NaraRangeCollectionProperties,
    private val clock: Clock,
) : NaraRangeCollectionPreviewUseCase {
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    override fun preview(command: NaraRangePreviewCommand): NaraRangePreviewResult {
        if (!properties.enabled) throw MateException(NaraRangeCollectionErrorCode.DISABLED)
        // 목록 완료는 상세 확보의 증거가 아니므로 상세 요청에서 목록의 미수집 판정을 재사용하지 않는다.
        if (!command.selection.collectionProfile.permits(command.mode)) {
            throw MateException(NaraRangeCollectionErrorCode.INVALID_INPUT)
        }
        val asOf = clock.instant()
        // 극단 날짜를 SQL이나 서울 시각으로 변환하기 전에 원천 표현 범위를 검사한다.
        if (!NaraRangeRequestPlanner.validSelection(
                command.selection,
                command.pageSize,
                asOf,
            )
        ) {
            throw MateException(NaraRangeCollectionErrorCode.INVALID_INPUT)
        }
        val snapshot = snapshots.read(command.selection, asOf)
        val plan = NaraRangeRequestPlanner.plan(command.selection, command.mode, command.pageSize, snapshot, asOf).requireRangePlan()
        return NaraRangePreviewResult(asOf, asOf.plusSeconds(120), plan)
    }
}

/** 순수 계획의 전체 거절을 공개된 복구 가능한 application 오류로 변환한다. 부분 계획은 반환하지 않는다. */
internal fun NaraRangePlanningDecision.requireRangePlan(): NaraRangeRequestPlan =
    when (this) {
        is NaraRangePlanningDecision.Planned -> plan
        is NaraRangePlanningDecision.Rejected -> throw MateException(
            when (reason) {
                NaraRangePlanningRejection.INVALID_INPUT -> NaraRangeCollectionErrorCode.INVALID_INPUT
                NaraRangePlanningRejection.LIMIT_EXCEEDED -> NaraRangeCollectionErrorCode.LIMIT_EXCEEDED
                NaraRangePlanningRejection.INVALID_HISTORY -> NaraRangeCollectionErrorCode.INVALID_HISTORY
            },
        )
    }

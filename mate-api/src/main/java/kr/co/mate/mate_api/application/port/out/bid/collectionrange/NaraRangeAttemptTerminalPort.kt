package kr.co.mate.mate_api.application.port.out.bid.collectionrange

import kr.co.mate.mate_api.domain.bid.collectioncoverage.NaraCollectionCoverageGroup
import kr.co.mate.mate_api.domain.bid.collectioncoverage.NaraCollectionCoveragePlan
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeAttemptBinding
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeAttemptTerminal
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangePolicyEvent
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeTargetStatus

/** 기존 group→target/attempt→run/op 잠금 아래 종료 사실만 읽고 저장한다. 원문 JSON은 읽지 않는다. */
interface NaraRangeAttemptTerminalPort {
    /**
     * 한 시도의 불변 결과를 최대 6개 그룹과 함께 복원한다.
     * @param attemptId 실제 원래 시도 ID다.
     * @return 아직 확정하지 않았으면 null이며 행이 불완전하면 NRC010이다.
     */
    fun findReceipt(attemptId: Long): NaraRangeAttemptTerminal?

    /**
     * 실제 인증 행의 그룹만 읽는다. caller가 run의 고정 plan과 처리 시점을 대조한다.
     * @param runId 현재 operation 잠금 아래 확정한 실제 run이다.
     * @return 존재하는 최대 6개 인증 그룹이다. 6개 초과면 전체 NRC002다.
     */
    fun verifiedGroups(runId: Long): Set<NaraCollectionCoverageGroup>

    /**
     * 실패 행이 있는 실제 terminal job의 그룹을 집계한다. 이 사실만으로 원천/정규화 원인을 판정하지 않는다.
     * @param runId 현재 상위 잠금 아래 조회할 실행이다.
     * @return FAILED job 또는 실패 항목이 있는 PARTIALLY_PROCESSED job의 그룹이다. 원인 판정은 별도 조회 증명이 필요하다.
     */
    fun terminalFailureGroups(runId: Long): Set<NaraCollectionCoverageGroup>

    /**
     * 선택 범위와 겹친 전체 이력을 상한 안에서 읽는다. 최근 N개로 자르지 않는다.
     * @param plan 서버의 고정 그룹·반개구간이다.
     * @return 최대 10,000개 이력이며 초과·손상은 NRC002/NRC010으로 전체 거절한다.
     */
    fun policyHistory(plan: NaraCollectionCoveragePlan): List<NaraRangePolicyEvent>

    /**
     * 이미 확보한 group 잠금 안에서 다음 순서의 사건만 저장한다.
     * @param events 최대 6개의 실제 인증 성공 또는 명시 최종 실패다. 빈 목록은 아무 일도 만들지 않는다.
     * @throws kr.co.mate.mate_api.global.exception.MateException 순서 충돌·중복 내용은 전체 rollback한다.
     */
    fun saveEvents(events: List<NaraRangePolicyEvent>)

    /**
     * 현재 시도 대상의 상태와 모든 그룹 예약을 함께 바꾼다.
     * @param binding 원래 활성 시도이며 현재 target 포인터가 일치해야 한다.
     * @param status SUCCEEDED/NEEDS_REVIEW는 해제하고 RETRY_WAIT는 원 계획 전체 예약을 유지한다.
     * @throws kr.co.mate.mate_api.global.exception.MateException 기대 상태·행 수가 다르면 NRC010으로 rollback한다.
     */
    fun saveTargetTransition(
        binding: NaraRangeAttemptBinding,
        status: NaraRangeTargetStatus,
    )

    /**
     * 최초 영수증과 그룹 결과를 같은 transaction에 저장한 뒤 실제 DB 정밀도로 읽는다.
     * @param receipt 현재 잠금과 실제 인증·보고로 계산한 불변 결과다.
     * @return 최초 응답과 replay에서 동일하게 사용할 DB readback 결과다.
     * @throws kr.co.mate.mate_api.global.exception.MateException 중복 저장·내용 손상은 rollback한다.
     */
    fun saveReceipt(receipt: NaraRangeAttemptTerminal): NaraRangeAttemptTerminal
}

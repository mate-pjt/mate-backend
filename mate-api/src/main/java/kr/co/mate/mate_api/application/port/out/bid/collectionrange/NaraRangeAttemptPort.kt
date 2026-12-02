package kr.co.mate.mate_api.application.port.out.bid.collectionrange

import kr.co.mate.mate_api.application.port.out.bid.collectionrange.command.NaraRangeAttemptBindSaveCommand
import kr.co.mate.mate_api.application.port.out.bid.collectionrange.command.NaraRangeAttemptPrepareSaveCommand
import kr.co.mate.mate_api.application.port.out.bid.collectionrange.command.NaraRangeLeaseRenewSaveCommand
import kr.co.mate.mate_api.application.port.out.bid.collectionrange.command.NaraRangeNextAttemptSaveCommand
import kr.co.mate.mate_api.domain.bid.collectioncoverage.NaraCollectionCoverageGroup
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeAttemptBinding
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeAttemptTargetState
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeReservationStatus

/** group→target/attempt 잠금 안에서 서버 시도와 최초 run 연결을 저장한다. 외부 호출은 하지 않는다. */
interface NaraRangeAttemptPort {
    /**
     * 실제 RETRY_WAIT 영수증과 현재 정책을 확인한 뒤 전체 고정 계획의 다음 시도를 한 번 준비한다.
     * @param command group→target/이전 attempt 잠금 아래 확인한 원래 계획과 새 준비 시각이다.
     * @return 다음 attempt ID이며 기존 첫 prepare 계약을 대신하지 않는다.
     * @throws kr.co.mate.mate_api.global.exception.MateException 현재 포인터/상태/번호가 다르면 NRC010으로 전체 rollback한다.
     */
    fun insertNextPrepared(command: NaraRangeNextAttemptSaveCommand): Long

    /**
     * 시도 ID 한 개의 원래 연결과 현재 lease를 잠금 없이 읽는다.
     * @param attemptId 현재 target 포인터와 무관하게 이력을 확인할 실제 시도다.
     * @return 없으면 null이다. 다른 target에 속한 결과일 수 있으므로 호출자가 요청 identity와 대조해야 한다.
     * 여러 저장소를 함께 보는 호출자는 독립 read-only RR를 확보해야 하며 이 메서드는 격리를 바꾸지 않는다.
     * @throws kr.co.mate.mate_api.global.exception.MateException 저장된 연결·상태 형태 손상은 NRC010이다.
     */
    fun findAttempt(attemptId: Long): NaraRangeAttemptBinding?

    /**
     * 그룹 잠금을 선택하기 위한 대상 identity를 읽는다. 이 읽기만으로 쓰기를 판단하지 않는다.
     * @param targetId 접수된 실제 대상이다.
     * @return 대상 없으면 null, 있으면 계획과 현재 상태다. 비활성 요청/RELEASED 예약도 identity 확인을 위해 반환한다.
     * 반환 자체는 신규 쓰기 권한이 아니며 호출자가 requestActive/allGroupsHeld/target 상태를 확인해야 한다.
     * @throws kr.co.mate.mate_api.global.exception.MateException 저장된 범위·그룹·enum이 손상됐으면 NRC010이다.
     */
    fun findTarget(targetId: Long): NaraRangeAttemptTargetState?

    /**
     * 이미 정렬된 group 잠금 뒤 대상 행을 잠그고 현재 값을 다시 읽는다.
     * @param targetId 사전 identity와 같은 대상이다.
     * @return 대상이 사라졌으면 null, 아니면 잠금 아래의 상태다.
     * @throws kr.co.mate.mate_api.global.exception.MateException 저장 연결 손상은 NRC010이다.
     */
    fun lockTarget(targetId: Long): NaraRangeAttemptTargetState?

    /**
     * 현재 target 잠금 뒤 그 target의 시도를 잠근다.
     * @param attemptId 현재 또는 과거에 같은 target에 연결된 실제 시도다.
     * @param expectedTargetId 갱신 복원에서는 SQL 잠금 전에 target 소속을 제한한다. 생략한 호출자는 currentAttemptId를 먼저 대조한다.
     * @return 기존 시도 또는 없음(null)이다. PREPARED의 claim은 null이다.
     * @throws kr.co.mate.mate_api.global.exception.MateException 저장된 claim 형태가 불완전하면 NRC010이다.
     */
    fun lockAttempt(
        attemptId: Long,
        expectedTargetId: Long? = null,
    ): NaraRangeAttemptBinding?

    /**
     * 처음 준비한 시도·그룹과 target.currentAttemptId를 함께 저장한다.
     * @param command 잠금 뒤 검증한 대상과 그룹, 서버 시각이다.
     * @return 최초 attempt ID다. 이 단계에서 run은 만들지 않는다.
     * @throws kr.co.mate.mate_api.global.exception.MateException 이미 연결된 target에 덮어쓰려 하면 NRC010이다.
     */
    fun insertPrepared(command: NaraRangeAttemptPrepareSaveCommand): Long

    /**
     * 같은 transaction에서 이미 잠근 group의 정책 순서를 읽는다.
     * @param groups 실제 시도에 선택된 그룹들이다.
     * @return 누락 없는 그룹별 순서다. PK 또는 timestamp를 순서로 대신하지 않는다.
     * @throws kr.co.mate.mate_api.global.exception.MateException 그룹 guard가 없거나 손상됐으면 NRC010이다.
     */
    fun policyWatermarks(groups: Set<NaraCollectionCoverageGroup>): Map<NaraCollectionCoverageGroup, Long>

    /**
     * 최초 연결 전 결정적 run key가 선점되지 않았는지 삭제된 행까지 확인한다.
     * @param collectionRunKey 호출자가 이미 advisory 잠금을 확보한 서버 발급 key다.
     * @throws kr.co.mate.mate_api.global.exception.MateException 기존 run이 하나라도 있으면 NRC010이다.
     */
    fun requireUnusedRunKey(collectionRunKey: String)

    /**
     * 최초 claim과 실제 run 연결·그룹 순서·target RUNNING을 함께 저장한다.
     * @param command 최초 생성된 run과 고정 처리 시각이다. 같은 key 복원에는 이 메서드를 다시 호출하지 않는다.
     * @throws kr.co.mate.mate_api.global.exception.MateException PREPARED/null binding을 벗어나면 전체 rollback한다.
     */
    fun bindFirstClaim(command: NaraRangeAttemptBindSaveCommand)

    /**
     * claim 이후 같은 그룹·실제 범위에 수락된 성공/reset 존재를 확인한다.
     * @param binding 쓰기는 group→target/attempt 잠금 뒤, 읽기는 동일 RR snapshot에서 대조한 최초 claim과 불변 계획이다.
     * @return 겹치는 VERIFIED_SUCCESS/ADMIN_RESUMED가 watermark 뒤에 있으면 true다. 무관 범위는 false다.
     */
    fun hasResetAfterClaim(binding: NaraRangeAttemptBinding): Boolean

    /**
     * terminal 자기 전이의 실제 성공 그룹만 제외하여 외부 reset을 확인한다.
     * @param binding 동일 TX에서 잠근 최초 claim이다.
     * @param ownVerifiedGroups 실제 인증과 함께 쓴 자기 성공 그룹이다.
     * @return 자기 성공 외의 겹치는 reset이 있으면 true다.
     */
    fun hasResetAfterClaim(
        binding: NaraRangeAttemptBinding,
        ownVerifiedGroups: Set<NaraCollectionCoverageGroup>,
    ): Boolean

    /**
     * 마지막 검산에서 모든 고정 그룹의 실제 예약 상태를 대조한다.
     * @param binding 동일 TX의 불변 대상과 그룹이다.
     * @param status 이번 terminal이 기대하는 HELD 또는 RELEASED다.
     * @return 행 수·그룹 집합·상태가 모두 정확히 일치할 때만 true다.
     */
    fun hasReservationState(
        binding: NaraRangeAttemptBinding,
        status: NaraRangeReservationStatus,
    ): Boolean

    /**
     * 확인한 마지막 순서·현재 lease가 그대로일 때 다음 한 개 갱신만 저장한다.
     * @param command 현재 claim과 고정 마감 아래에서 검증한 새 갱신이다. 최초 claim 값은 수정하지 않는다.
     * @throws kr.co.mate.mate_api.global.exception.MateException 비교값이나 현재 시간 조건이 달라졌으면 NRC013이다.
     */
    fun renewLease(command: NaraRangeLeaseRenewSaveCommand)
}

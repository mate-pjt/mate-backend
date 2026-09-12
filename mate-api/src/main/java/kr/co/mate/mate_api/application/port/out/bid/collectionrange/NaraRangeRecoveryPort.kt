package kr.co.mate.mate_api.application.port.out.bid.collectionrange

import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeAttemptBinding
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeAttemptTargetState
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeDispatchRecord
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeOperationalClosureReason
import java.time.Instant

/** 실행 후보의 bounded 조회와 상위 잠금 뒤 제출/운영 종료 저장만 담당한다. 외부 호출과 실패 정책은 포함하지 않는다. */
interface NaraRangeRecoveryPort {
    /**
     * 만료 정리를 실행 준비보다 먼저 수행할 대상만 읽는다. 후보 LIMIT은 성공 근거를 자르는 용도가 아니다.
     * @param now 후보 선정 시각이며 쓰기 전 잠금 뒤 재검산한다.
     * @param limit 1..100개의 처리량 상한이다.
     * @return queue/lease/hard/제출 마감에 걸린 실제 target ID다.
     */
    fun expiryCandidates(
        now: Instant,
        limit: Int,
    ): List<Long>

    /**
     * 첫 준비, 재시도 또는 제출 조정 대상의 ID를 읽는다.
     * @param now 후보 조회 시각이며 실행 허가는 아니다.
     * @param limit 1..100개의 처리량 상한이다.
     * @return 현재 후보 ID이며 중복 worker는 이후 상위 잠금과 실행권으로 조정한다.
     */
    fun dueCandidates(
        now: Instant,
        limit: Int,
    ): List<Long>

    /**
     * 현재 시도에 최초 제출 기록이 없을 때만 생성한다.
     * @param binding group→target/attempt 잠금 아래 대조한 시도다.
     * @param now 잠금 뒤 서버 시각이다.
     */
    fun ensureDispatch(
        binding: NaraRangeAttemptBinding,
        now: Instant,
    )

    /**
     * 상위 attempt 잠금 뒤 해당 제출 행을 읽는다.
     * @param attemptId 현재 고정 시도 ID다.
     * @return 아직 준비하지 않았으면 null이다. malformed 저장 상태는 NRC010이다.
     */
    fun findDispatch(attemptId: Long): NaraRangeDispatchRecord?

    /**
     * 호출 예약 또는 응답 반영을 같은 transaction에서 비교하여 저장한다.
     * @param expected 상위 잠금 안에서 읽은 기존 전체 상태다.
     * @param updated 단조 증가 횟수·고정 마감을 보존한 다음 상태다.
     * @throws kr.co.mate.mate_api.global.exception.MateException 저장 비교 충돌은 NRC010으로 rollback한다.
     */
    fun saveDispatch(
        expected: NaraRangeDispatchRecord,
        updated: NaraRangeDispatchRecord,
    )

    /**
     * 현재 대상의 예약을 해제하고 불변 운영 종료를 한 번 기록한다. 원천 실패/worker receipt는 쓰지 않는다.
     * @param target 잠근 현재 대상이며 currentAttempt가 그대로여야 한다.
     * @param reason 실제 서버 종료 사유다.
     * @param now 잠금과 run 종료 후 취득한 확정 시각이다.
     * @throws kr.co.mate.mate_api.global.exception.MateException 상태/행 수 충돌은 전체 rollback한다.
     */
    fun closeOperationally(
        target: NaraRangeAttemptTargetState,
        reason: NaraRangeOperationalClosureReason,
        now: Instant,
    )
}

package kr.co.mate.mate_api.domain.bid.collectionrange

import java.time.Instant
import java.util.UUID

/** 제출 확인은 실제 DAG identity 대조 결과이며 원천 수집 성공과 별개다. */
enum class NaraRangeDispatchState { READY, RECONCILING, CONFIRMED, CLOSED }

/** 외부 요청 횟수는 호출 전에 영속 예약한다. */
enum class NaraRangeDispatchAction { POST, GET }

/** 404와 응답 불명확은 제출 실패 확정이 아니다. */
enum class NaraRangeDispatchOutcome { MATCHED, NOT_FOUND, UNKNOWN, REJECTED }

/** 원천 실패 횟수와 분리한 서버 운영 종료 사유다. */
enum class NaraRangeOperationalClosureReason {
    QUEUE_EXPIRED,
    LEASE_EXPIRED,
    HARD_DEADLINE,
    RESET,
    DISPATCH_EXHAUSTED,
    DISPATCH_REJECTED,
    POLICY_REVIEW,
}

/** 한 시도의 유한 제출 상태다. 최초 제출 마감과 횟수는 재시작으로 초기화하지 않는다. */
data class NaraRangeDispatchRecord(
    val attemptId: Long,
    val state: NaraRangeDispatchState,
    val postCount: Int,
    val getCount: Int,
    val submissionDeadlineAt: Instant?,
    val nextActionAt: Instant,
    val token: UUID? = null,
    val tokenExpiresAt: Instant? = null,
    val action: NaraRangeDispatchAction? = null,
)

/** 예산 소진은 source 실패가 아니라 운영 검토다. 정상 대기에는 최초 POST 전 5분 마감을 적용하지 않는다. */
object NaraRangeDispatchPolicy {
    const val MAX_POSTS = 3
    const val MAX_GETS = 6
    const val SUBMISSION_SECONDS = 300L
    const val TOKEN_SECONDS = 30L
    const val RECONCILE_SECONDS = 15L

    /**
     * 마지막 영속 상태로 다음 외부 동작을 선택한다. 만료된 실행권은 이전 POST 완료를 추정하지 않고 GET으로 조정한다.
     * @param record 저장된 시도별 제출 기록이다.
     * @param now 상위 잠금 후의 서버 시각이다.
     * @return 아직 대기/확인/종료면 null이며 횟수 소진은 exhausted로 별도 판단한다.
     */
    fun nextAction(
        record: NaraRangeDispatchRecord,
        now: Instant,
    ): NaraRangeDispatchAction? {
        if (record.state == NaraRangeDispatchState.CONFIRMED || record.state == NaraRangeDispatchState.CLOSED) return null
        if (record.nextActionAt > now || record.tokenExpiresAt?.let { now < it } == true || exhausted(record, now)) return null
        return if (record.token != null || record.state == NaraRangeDispatchState.RECONCILING) {
            NaraRangeDispatchAction.GET
        } else {
            NaraRangeDispatchAction.POST
        }
    }

    /**
     * 현재 조정에 필요한 다음 동작의 예산 소진 여부를 계산한다.
     * @param record 동일 시도의 고정 마감과 호출 횟수다.
     * @param now 잠금 후 서버 시각이다.
     * @return 확인/종료 상태는 false이며 새 호출을 할 수 없으면 true다.
     */
    fun exhausted(
        record: NaraRangeDispatchRecord,
        now: Instant,
    ): Boolean {
        if (record.state == NaraRangeDispatchState.CONFIRMED || record.state == NaraRangeDispatchState.CLOSED) return false
        if (record.submissionDeadlineAt?.let { now >= it } == true) return true
        // 마지막 호출 횟수를 예약한 순간 종료하지 않는다. 고정 마감 안의 유효 실행권은 응답 기회를 보존한다.
        if (record.tokenExpiresAt?.let { now < it } == true) return false
        val reconcile = record.token != null || record.state == NaraRangeDispatchState.RECONCILING
        return if (reconcile) record.getCount >= MAX_GETS else record.postCount >= MAX_POSTS
    }
}

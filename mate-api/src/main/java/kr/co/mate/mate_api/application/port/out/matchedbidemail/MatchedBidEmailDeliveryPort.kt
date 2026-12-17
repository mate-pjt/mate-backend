package kr.co.mate.mate_api.application.port.out.matchedbidemail

import kr.co.mate.mate_api.domain.matchedbidemail.MatchedBidEmailCard
import kr.co.mate.mate_api.domain.matchedbidemail.MatchedBidEmailJobStatus
import kr.co.mate.mate_api.domain.matchedbidemail.MatchedBidEmailRetryDecision
import kr.co.mate.mate_api.domain.matchedbidemail.MatchedBidEmailWindow
import java.time.Duration
import java.time.Instant
import java.util.UUID

/** 전달에 필요한 짧은 원자적 저장 연산이다. 모든 연산은 호출자의 독립 transaction 안에서 수행한다. */
interface MatchedBidEmailDeliveryPort {
    /**
     * @param limits 현재 짧은 저장 구간의 문장 실행·잠금 대기 한도
     * 이후 조회·갱신에도 적용하며 다른 연결이나 transaction에 누출하지 않는다. DB 실패는 호출자에게 전파한다.
     */
    fun limit(limits: MatchedBidEmailDatabaseLimits)

    /**
     * @param now 정리에 사용하는 현재 시각
     * @param staleSending 시작 후 접수가 확인되지 않은 작업을 UNKNOWN으로 닫을 경과 시간
     * @param count 이번 정리의 최대 작업 수. 옛 회차도 포함한다.
     * @return 정리한 수. 0은 대상 부재 또는 다른 작업자가 잠금을 보유함을 뜻한다.
     * 오래된 SENDING은 미접수로 해석하지 않으며, 시작하지 않은 만료 작업만 EXPIRED로 닫는다.
     */
    fun cleanup(
        now: Instant,
        staleSending: Duration,
        count: Int,
    ): Int

    /**
     * @param window 발송을 새로 시작할 수 있는 최신 회차
     * @param now 확보 기준 시각
     * @param lease 시작 전 다른 작업자의 재확보를 막는 기간
     * @param excludedIds 같은 실행에서 이미 다룬 작업. 한 작업의 실패가 다른 작업을 막지 않게 제외한다.
     * @return 새 시작 권한. null이면 현재 확보할 수 있는 작업이 없다.
     */
    fun claim(
        window: MatchedBidEmailWindow,
        now: Instant,
        lease: Duration,
        excludedIds: Set<Long>,
    ): MatchedBidEmailClaim?

    /**
     * @param claim Account 잠금 이후 확인할 확보 정보
     * @return 현재 권한과 일치하는 잠금 작업. null이면 다른 작업자가 갱신했거나 이미 시작했다.
     */
    fun lockClaim(claim: MatchedBidEmailClaim): MatchedBidEmailClaim?

    /**
     * @param accountId 잠근 계정의 맞춤 이메일 선택을 읽을 식별자
     * @return 현재 ON이면 true, 행 부재 또는 OFF이면 false
     */
    fun isEnabled(accountId: Long): Boolean

    /**
     * @param jobId 시작을 확인 중인 작업
     * @return 아직 공개되고 삭제되지 않은 공고의 저장 당시 카드와 발송 시점의 공고번호·참가 지역. 전부 제외되면 두 자료 모두 비어 있다.
     * 저장 형식 오류는 내용을 숨긴 내부 오류로 전파한다. 현재 필터로 추천을 다시 계산하지 않는다.
     */
    fun visibleCards(jobId: Long): MatchedBidEmailVisibleCards

    /**
     * @param claim 현재 잠근 시작 전 작업
     * @param status 발송 없이 종료할 EXPIRED, INELIGIBLE 또는 SKIPPED_EMPTY
     * @param now 종료 시각
     * 권한이 바뀌면 저장하지 않고 내부 오류를 전파한다.
     */
    fun closeUnstarted(
        claim: MatchedBidEmailClaim,
        status: MatchedBidEmailJobStatus,
        now: Instant,
    )

    /**
     * @param claim 현재 잠근 유효 시작 권한
     * @param payload 이번 시도의 현재 수신처와 저장된 추천 중 공개된 카드
     * @param now 시작 확정 시각. 성공한 commit 이후 제출 검증을 통과하면 외부 호출을 최대 한 번 수행한다.
     * @return 같은 결과만 재기록할 수 있는 시도 식별 정보
     * 작업 SENDING과 시도 저장은 원자적이며 충돌·저장 오류는 전체 rollback한다.
     */
    fun begin(
        claim: MatchedBidEmailClaim,
        payload: MatchedBidEmailPayload,
        now: Instant,
    ): MatchedBidEmailAttempt

    /**
     * @param attempt 외부 호출 전에 확정한 작업·시도번호·권한
     * @param outcome 해당 시도의 접수 근거와 허용된 안전한 원인. 내용·예외 문구는 포함하지 않는다.
     * @param decision 같은 호출 결과와 고정 회차로 계산한 후속 상태
     * @param now 결과 관찰 시각. 저장 재시도에도 동일한 값을 사용한다.
     * @return 동일 결과가 이미 저장됐거나 이번에 저장했으면 true. 권한 불일치·허용되지 않는 늦은 결과면 false
     * 같은 시도의 결과가 이미 저장됐다면 현재 작업이 더 진행됐어도 확인만 하고 true를 반환한다.
     * UNKNOWN에서 SENT 정리는 동일 시도·권한의 ACCEPTED에만 허용한다. 저장 실패는 전파하며 외부 호출하지 않는다.
     */
    fun finish(
        attempt: MatchedBidEmailAttempt,
        outcome: MatchedBidEmailMailResult,
        decision: MatchedBidEmailRetryDecision,
        now: Instant,
    ): Boolean
}

/** 아직 외부 호출을 시작하지 않은 작업의 현재 권한. lease가 지난 값으로 시작할 수 없다. */
data class MatchedBidEmailClaim(
    val jobId: Long,
    val accountId: Long,
    val token: UUID,
    val expiresAt: Instant,
    val attemptCount: Int,
    val window: MatchedBidEmailWindow,
)

/** 저장한 추천 카드의 내용은 보존하고, 발송할 때 확인한 표시 정보는 공고 ID로 연결한다. */
class MatchedBidEmailVisibleCards(
    val cards: List<MatchedBidEmailCard>,
    val listings: Map<Long, MatchedBidEmailListing>,
)

/** 이미 시작 확정된 외부 시도다. 이 값 자체를 복구 큐에 넣어 메일을 재호출해서는 안 된다. */
class MatchedBidEmailAttempt(
    val jobId: Long,
    val attemptNo: Int,
    val token: UUID,
    val window: MatchedBidEmailWindow,
    val payload: MatchedBidEmailPayload,
)

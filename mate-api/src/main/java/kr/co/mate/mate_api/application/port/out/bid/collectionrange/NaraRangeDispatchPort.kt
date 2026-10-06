package kr.co.mate.mate_api.application.port.out.bid.collectionrange

import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeDispatchAction
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeDispatchOutcome
import java.time.Instant
import java.util.UUID

/** 잠금 밖 외부 호출 입력이다. 범위나 인증 비밀을 담지 않고 서버 저장 identity만 전달한다. */
data class NaraRangeDispatchWork(
    val requestId: Long,
    val targetId: Long,
    val attemptId: Long,
    val dagRunId: String,
    val token: UUID,
    val action: NaraRangeDispatchAction,
    val tokenExpiresAt: Instant,
)

/**
 * 호출자가 영속 예약한 범위 수집의 한 업무 전송 시도를 수행한다. 일시 장애의 업무 재시도는 호출자가 소유한다.
 * 401 인증 거절만 같은 ID·본문으로 한 번 복구하며, 인증을 포함한 전체 호출은 15초 안에 끝낸다.
 */
interface NaraRangeDispatchPort {
    /**
     * 서버의 결정적 DAG에 제출하거나 기존 실행의 정확한 conf를 확인한다. DB transaction 밖에서만 호출한다.
     * @param work 호출자가 영속 예약한 한 업무 전송 시도로, 양수 ID와 그 시도로 파생한 DAG 실행 ID다.
     * 인증 복구에도 이 ID와 본문을 유지하며 새로운 업무 시도를 예약하거나 내부에서 업무 재시도하지 않는다.
     * @return MATCHED만 실제 제출 확인이다. timeout/409/손상 응답은 UNKNOWN, DAG API의 404만 NOT_FOUND이며 원천 실패가 아니다.
     * 토큰 발급의 일시 실패는 UNKNOWN이고, 인증/권한/입력 거절이나 다른 실행 identity 응답은 REJECTED다.
     * 인증 대기·발급·401 복구부터 응답 body 완료까지 전체 15초, 연결 3초, 읽기 무응답 10초,
     * body 256KiB를 넘기면 취소하여 UNKNOWN을 반환한다.
     * @throws IllegalArgumentException ID가 양수가 아니거나 결정적 DAG 실행 ID와 맞지 않으면 HTTP 전에 거절한다.
     * @throws kr.co.mate.mate_api.global.exception.MateException 외부 수집 비활성 환경에서는 제출과 기존 실행 확인 모두
     * HTTP 요청 전에 RT001로 거절한다. 이 정책 거절은 전송 결과 UNKNOWN으로 바꾸지 않는다.
     */
    fun execute(work: NaraRangeDispatchWork): NaraRangeDispatchOutcome
}

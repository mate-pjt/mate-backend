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

/** Airflow 단일 HTTP 호출이다. 내부 retry가 없으며 횟수는 호출자가 미리 영속 예약한다. */
interface NaraRangeDispatchPort {
    /**
     * 서버의 결정적 DAG에 제출하거나 기존 실행의 정확한 conf를 확인한다. DB transaction 밖에서만 호출한다.
     * @param work 같은 시도에 영속 예약한 한 번의 HTTP 동작으로, 양수 ID와 그 시도로 파생한 DAG 실행 ID다.
     * @return MATCHED만 실제 제출 확인이다. timeout/409/손상 응답은 UNKNOWN, 404는 NOT_FOUND이며 원천 실패가 아니다.
     * 명시적 권한/입력 거절이나 다른 실행 identity 응답은 REJECTED다.
     * 응답 body까지 15초, 연결 3초, 읽기 무응답 10초, body 256KiB를 넘기면 취소하여 UNKNOWN을 반환한다.
     * @throws IllegalArgumentException ID가 양수가 아니거나 결정적 DAG 실행 ID와 맞지 않으면 HTTP 전에 거절한다.
     * @throws kr.co.mate.mate_api.global.exception.MateException 외부 수집 비활성 환경에서는 제출과 기존 실행 확인 모두
     * HTTP 요청 전에 RT001로 거절한다. 이 정책 거절은 전송 결과 UNKNOWN으로 바꾸지 않는다.
     */
    fun execute(work: NaraRangeDispatchWork): NaraRangeDispatchOutcome
}

package kr.co.mate.mate_api.application.port.input.bid.collectionrange

import java.util.UUID

/** 이미 접수된 실제 target에 시도 identity를 준비한다. 범위·그룹·페이지 크기는 저장값만 사용한다. */
data class NaraRangeAttemptPrepareCommand(
    val targetId: Long,
)

/**
 * 서버가 준비한 DAG identity와 최초 논리 작업자를 대조하는 입력이다. claimKey는 인증 토큰이 아니다.
 * 소비자는 고정 namespace UUIDv5(DAG run ID+논리 task ID+map index, try_number 제외)로 같은 키를 복원한다.
 */
data class NaraRangeAttemptClaimCommand(
    val requestId: Long,
    val targetId: Long,
    val attemptId: Long,
    val dagRunId: String,
    val claimKey: UUID,
)

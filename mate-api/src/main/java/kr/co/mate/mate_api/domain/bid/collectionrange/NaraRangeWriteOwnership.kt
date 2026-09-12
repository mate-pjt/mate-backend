package kr.co.mate.mate_api.domain.bid.collectionrange

import java.util.UUID

/** 최초 run 연결에서 발급한 논리 작업자다. 인증 비밀이나 transaction 밖의 저장 허가가 아니다. */
data class NaraRangeWriteOwnership(
    val attemptId: Long,
    val runId: Long,
    val claimKey: UUID,
    val generation: Long,
)

/** 서버의 job 선점·소진 검산만 저장 owner를 얻는다. 만료 우회 권한이 아니며 HTTP로 노출하지 않는다. */
enum class NaraRangeWritePurpose { SERVER_JOB_CLAIM, SERVER_EXHAUSTED_RECOVERY, OWNED_WRITE }

/** 처리권 거절 사유다. 원천 실패나 Job 재시도 횟수 소모로 해석하지 않는다. */
enum class NaraRangeWriteRejection { IDENTITY, INACTIVE, RESET, NOT_STARTED, HARD_DEADLINE, LEASE_EXPIRED }

package kr.co.mate.mate_api.application.port.input.bid.collectionrange

/** 실행 worker가 이미 알고 있는 세 identity를 대조해 연결된 접수 현황을 읽는 입력이다. */
data class NaraRangeAttemptProgressQuery(
    val requestId: Long,
    val targetId: Long,
    val attemptId: Long,
)

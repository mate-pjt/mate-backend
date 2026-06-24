package kr.co.mate.mate_api.application.port.input.bid.sourcepayload

/**
 * recovery scan 한 번의 제출 결과다.
 *
 * 실제 처리 성공 여부는 비동기 processing 결과로 결정되므로 여기서는 후보 조회와 제출까지만 표현한다.
 */
data class SourcePayloadRecoveryResult(
    val candidateCount: Int,
    val submittedCount: Int,
    val submissionFailedCount: Int,
)

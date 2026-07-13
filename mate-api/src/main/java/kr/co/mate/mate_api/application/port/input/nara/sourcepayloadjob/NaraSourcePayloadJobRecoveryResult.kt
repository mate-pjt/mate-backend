package kr.co.mate.mate_api.application.port.input.nara.sourcepayloadjob

/**
 * 나라장터 원문 처리 Job 복구 작업의 실행 결과다.
 */
data class NaraSourcePayloadJobRecoveryResult(
    val candidateCount: Int,
    val submittedCount: Int,
    val submissionFailedCount: Int,
    val exhaustedFailedCount: Int,
)

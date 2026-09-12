package kr.co.mate.mate_api.adapter.input.web.bid.response

import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangeAttemptTerminalResult
import java.time.Instant

/** 저장된 종료 결과다. replay도 최초 시각·상태를 보존하며 현재 처리권을 부여하지 않는다. */
data class NaraRangeAttemptTerminalResponse(
    val requestId: String,
    val targetId: String,
    val attemptId: String,
    val runId: Long,
    val generation: String,
    val outcome: String,
    val terminalAt: Instant,
    val targetStatus: String,
    val groups: List<NaraRangeTerminalGroupResponse>,
    val replay: Boolean,
)

/** 최대 실패 수는 그룹 window 내 구간별 수의 최댓값이다. nextEligibleAt null은 성공 또는 검토 필요다. */
data class NaraRangeTerminalGroupResponse(
    val sourceOperation: String,
    val queryType: String,
    val outcome: String,
    val maxConsecutiveFailureCount: Int,
    val nextEligibleAt: Instant?,
)

/**
 * 서버가 읽어 복원한 불변 결과를 큰 식별자 손실 없이 노출한다.
 * @receiver 최초 확정 또는 동일 보고 재전송의 저장 결과다.
 * @return 원문·인증 비밀·임의 오류 메시지를 포함하지 않는 200 응답 본문이다.
 */
fun NaraRangeAttemptTerminalResult.toResponse(): NaraRangeAttemptTerminalResponse =
    with(receipt) {
        NaraRangeAttemptTerminalResponse(
            requestId.toString(),
            targetId.toString(),
            ownership.attemptId.toString(),
            ownership.runId,
            ownership.generation.toString(),
            outcome.name,
            terminalAt,
            targetStatus.name,
            groups.map {
                NaraRangeTerminalGroupResponse(
                    it.group.sourceOperation.name,
                    it.group.queryType.name,
                    it.outcome.name,
                    it.maxConsecutiveFailureCount,
                    it.nextEligibleAt,
                )
            },
            replay,
        )
    }

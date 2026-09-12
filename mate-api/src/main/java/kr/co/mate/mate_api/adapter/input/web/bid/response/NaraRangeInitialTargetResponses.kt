package kr.co.mate.mate_api.adapter.input.web.bid.response

import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangeInitialTarget
import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangeInitialTargetResult
import java.time.OffsetDateTime

/** 최초 선택 응답이다. nextCheckAt=null은 INITIAL 의미이며 미래 재확인 예약을 뜻하지 않는다. */
data class NaraRangeInitialTargetResponse(
    val targetId: Long,
    val bidNoticeId: Long,
    val bidNoticeNo: String,
    val bidNoticeOrder: String,
    val businessType: String,
    val sourceOperation: String,
    val requestKey: String,
    val selectionOrigin: String = "INITIAL",
    val nextCheckAt: OffsetDateTime? = null,
)

/** 최초 선택의 실제 시각·대상 수와 미확인 수를 원래 실행 단계에 연결해 반환하는 HTTP 응답이다. */
data class NaraRangeInitialTargetsResponse(
    val collectionRunId: Long,
    val operation: String,
    val phase: String,
    val selectedAt: OffsetDateTime,
    val selectedTargetCount: Int,
    val blockedNoticeCount: Int,
    val targets: List<NaraRangeInitialTargetResponse>,
    val duplicate: Boolean,
) {
    companion object {
        /**
         * 저장 결과만 HTTP 응답으로 옮기며 원천 선택·시각·대상을 재계산하지 않는다.
         * @param result 같은 처리권 아래 확정되거나 멱등 복원된 최초 선택이다.
         * @return INITIAL과 null nextCheckAt을 명시한 실제 대상 목록이다. 0건도 빈 목록으로 보존한다.
         * @throws IllegalStateException 대상의 원천 operation이 둘 다 있거나 없으면 잘못된 내부 결과로 거절한다.
         */
        fun from(result: NaraRangeInitialTargetResult) =
            NaraRangeInitialTargetsResponse(
                result.collectionRunId,
                result.operation.name,
                result.phase.name,
                result.selectedAt,
                result.selectedTargetCount,
                result.blockedNoticeCount,
                result.targets.map(::target),
                result.duplicate,
            )

        /** BASE 계열과 RESULT 계열 중 정확히 하나만 있는 내부 선택을 동일 wire 필드로 옮긴다. */
        private fun target(value: NaraRangeInitialTarget): NaraRangeInitialTargetResponse {
            check((value.baseSourceOperation == null) != (value.resultSourceOperation == null))
            return NaraRangeInitialTargetResponse(
                value.targetId,
                value.bidNoticeId,
                value.bidNoticeNo,
                value.bidNoticeOrder,
                value.businessType.name,
                value.baseSourceOperation?.name ?: requireNotNull(value.resultSourceOperation).name,
                value.requestKey,
            )
        }
    }
}

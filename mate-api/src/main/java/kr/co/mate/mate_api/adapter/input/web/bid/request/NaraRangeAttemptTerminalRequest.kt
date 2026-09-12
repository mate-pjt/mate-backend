package kr.co.mate.mate_api.adapter.input.web.bid.request

import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangeAttemptTerminalCommand
import kr.co.mate.mate_api.domain.bid.collectioncoverage.NaraCollectionCoverageGroup
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeFinalFailureKind
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeFinalGroupFailure
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeTerminalOutcome
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeWriteOwnership
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraSourceOperation
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraBidNoticeQueryType
import kr.co.mate.mate_api.global.exception.MateException
import kr.co.mate.mate_api.global.exception.NaraRangeCollectionErrorCode
import tools.jackson.databind.annotation.JsonDeserialize
import java.util.UUID

/** 기존 internal 인증 아래 받는 최종 보고다. 범위·실패 횟수·시각을 client가 지정하지 못한다. */
data class NaraRangeAttemptTerminalRequest(
    @param:JsonDeserialize(using = NaraRangeStrictStringDeserializer::class) val requestId: String,
    @param:JsonDeserialize(using = NaraRangeStrictStringDeserializer::class) val targetId: String,
    val runId: Long,
    @param:JsonDeserialize(using = NaraRangeStrictStringDeserializer::class) val claimKey: String,
    @param:JsonDeserialize(using = NaraRangeStrictStringDeserializer::class) val generation: String,
    val outcome: NaraRangeTerminalOutcome,
    val failedGroups: List<NaraRangeFinalGroupFailureRequest>,
) {
    /**
     * 큰 식별자를 손실 없이 읽고 중복 그룹을 지우지 않고 거절한다.
     * @param attemptId 실제 시도 path ID의 양수 Long 십진 문자열이다.
     * @return 형식만 검산한 보고이며 현재 처리권·원천/정규화 근거는 저장 경계에서 판단한다.
     * @throws MateException 범위 밖 ID, UUID, 6개 초과·중복 그룹 또는 성공과 실패 보고 혼재는 NRC001이다.
     */
    fun toCommand(attemptId: String): NaraRangeAttemptTerminalCommand {
        if (runId <= 0 ||
            failedGroups.size > 6 ||
            failedGroups.map { it.sourceOperation to it.queryType }.toSet().size != failedGroups.size ||
            (outcome == NaraRangeTerminalOutcome.SUCCEEDED && failedGroups.isNotEmpty())
        ) {
            invalid()
        }
        val key =
            try {
                UUID.fromString(claimKey)
            } catch (_: IllegalArgumentException) {
                invalid()
            }
        if (!key.toString().equals(claimKey, ignoreCase = true)) invalid()
        return NaraRangeAttemptTerminalCommand(
            rangePositiveLong(requestId),
            rangePositiveLong(targetId),
            NaraRangeWriteOwnership(rangePositiveLong(attemptId), runId, key, rangePositiveLong(generation)),
            outcome,
            failedGroups.map { NaraRangeFinalGroupFailure(NaraCollectionCoverageGroup(it.sourceOperation, it.queryType), it.failureKind) },
        )
    }

    private fun invalid(): Nothing = throw MateException(NaraRangeCollectionErrorCode.INVALID_INPUT)
}

/** SOURCE_RETRIES_EXHAUSTED는 최종 재시도 소진 보고이며 단순 HTTP 오류 수신이나 polling 소진이 아니다. */
data class NaraRangeFinalGroupFailureRequest(
    val sourceOperation: NaraSourceOperation,
    val queryType: NaraBidNoticeQueryType,
    val failureKind: NaraRangeFinalFailureKind,
)

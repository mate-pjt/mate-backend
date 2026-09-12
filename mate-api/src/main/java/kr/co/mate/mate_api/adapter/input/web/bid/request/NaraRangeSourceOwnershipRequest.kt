package kr.co.mate.mate_api.adapter.input.web.bid.request

import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeWriteOwnership
import kr.co.mate.mate_api.global.exception.MateException
import kr.co.mate.mate_api.global.exception.NaraRangeCollectionErrorCode
import tools.jackson.databind.annotation.JsonDeserialize

/** 원문 접수의 공통 owner다. 큰 ID와 generation은 숫자가 아닌 십진 문자열이다. */
data class NaraRangeSourceOwnershipRequest(
    @param:JsonDeserialize(using = NaraRangeStrictStringDeserializer::class) val attemptId: String,
    @param:JsonDeserialize(using = NaraRangeStrictStringDeserializer::class) val claimKey: String,
    @param:JsonDeserialize(using = NaraRangeStrictStringDeserializer::class) val generation: String,
) {
    /**
     * 원문의 실제 실행과 owner identity를 결합하며 현재 권한은 저장 transaction에서 판정한다.
     * @param runId 원문 최상위 collectionRunId 숫자이며 owner가 있으면 필수다.
     * @return 형식 검산만 마친 원래 처리권이다.
     * @throws MateException 누락 run·양수 문자열·표준 UUID 오류는 NRC001이다.
     */
    fun toOwnership(runId: Long?): NaraRangeWriteOwnership {
        if (runId == null || runId <= 0) throw MateException(NaraRangeCollectionErrorCode.INVALID_INPUT)
        return NaraRangeWriteOwnership(rangePositiveLong(attemptId), runId, rangeUuid(claimKey), rangePositiveLong(generation))
    }
}

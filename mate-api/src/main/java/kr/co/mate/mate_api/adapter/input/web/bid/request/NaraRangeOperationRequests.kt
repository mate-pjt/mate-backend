package kr.co.mate.mate_api.adapter.input.web.bid.request

import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangeOperationCommand
import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangeOperationFailureCommand
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeWriteOwnership
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperation
import kr.co.mate.mate_api.global.exception.MateException
import kr.co.mate.mate_api.global.exception.NaraRangeCollectionErrorCode
import tools.jackson.databind.annotation.JsonDeserialize

/** 단계 종료의 flat identity다. runId만 기존 숫자 계약이고 나머지 ID는 문자열 coercion을 금지한다. */
data class NaraRangeOperationRequest(
    @param:JsonDeserialize(using = NaraRangeStrictStringDeserializer::class) val requestId: String,
    @param:JsonDeserialize(using = NaraRangeStrictStringDeserializer::class) val targetId: String,
    val runId: Long,
    @param:JsonDeserialize(using = NaraRangeStrictStringDeserializer::class) val claimKey: String,
    @param:JsonDeserialize(using = NaraRangeStrictStringDeserializer::class) val generation: String,
) {
    /**
     * path 단계와 flat identity를 기존 처리권으로 변환한다.
     * @param attemptId 실제 시도 ID 문자열이다.
     * @param operation 등록 단계 이름이며 알 수 없는 값은 거절한다.
     * @return 새로운 범위나 처리권을 만들지 않는 application 입력이다.
     * @throws MateException 잘못된 ID/UUID/단계 이름은 NRC001이다.
     */
    fun toCommand(
        attemptId: String,
        operation: String,
    ): NaraRangeOperationCommand {
        if (runId <= 0) throw MateException(NaraRangeCollectionErrorCode.INVALID_INPUT)
        val selected =
            NaraCollectionRunOperation.entries.firstOrNull { it.name == operation }
                ?: throw MateException(NaraRangeCollectionErrorCode.INVALID_INPUT)
        return NaraRangeOperationCommand(
            rangePositiveLong(requestId),
            rangePositiveLong(targetId),
            NaraRangeWriteOwnership(rangePositiveLong(attemptId), runId, rangeUuid(claimKey), rangePositiveLong(generation)),
            selected,
        )
    }
}

/** 실패도 같은 flat identity이며 코드·메시지 제한은 기존 application 실패 계약이 검산한다. */
data class NaraRangeOperationFailureRequest(
    @param:JsonDeserialize(using = NaraRangeStrictStringDeserializer::class) val requestId: String,
    @param:JsonDeserialize(using = NaraRangeStrictStringDeserializer::class) val targetId: String,
    val runId: Long,
    @param:JsonDeserialize(using = NaraRangeStrictStringDeserializer::class) val claimKey: String,
    @param:JsonDeserialize(using = NaraRangeStrictStringDeserializer::class) val generation: String,
    val errorCode: String,
    val errorMessage: String,
) {
    /**
     * 같은 종료 identity와 오류 정보를 전달한다.
     * @param attemptId 실제 시도 ID다.
     * @param operation 실패를 보고하는 등록 단계 이름이다.
     * @return 기존 처리권과 오류 요약이며 완료 여부를 추정하지 않는다.
     * @throws MateException identity 문자열이 잘못됐으면 NRC001이다.
     */
    fun toCommand(
        attemptId: String,
        operation: String,
    ): NaraRangeOperationFailureCommand =
        NaraRangeOperationFailureCommand(
            NaraRangeOperationRequest(requestId, targetId, runId, claimKey, generation).toCommand(attemptId, operation),
            errorCode,
            errorMessage,
        )
}

package kr.co.mate.mate_api.application.service.nara.sourcepayloadjob

import kr.co.mate.mate_api.domain.nara.entity.enums.NaraSourcePayloadType
import org.springframework.stereotype.Component

/** 선택적으로 등록되는 Job 종류별 최종 실패 handler를 검증하고 조회한다. */
@Component
class NaraSourcePayloadJobTerminalFailureHandlerRegistry(
    handlers: List<NaraSourcePayloadJobTerminalFailureHandler>,
) {
    private val handlersByType: Map<NaraSourcePayloadType, NaraSourcePayloadJobTerminalFailureHandler>

    init {
        val duplicatedTypes =
            handlers
                .groupingBy { it.payloadType }
                .eachCount()
                .filterValues { count -> count != 1 }
                .keys
        require(duplicatedTypes.isEmpty()) {
            "나라장터 원문 Job 최종 실패 handler가 중복 등록됐습니다. payloadTypes=$duplicatedTypes"
        }
        handlersByType = handlers.associateBy { it.payloadType }
        require(handlersByType.containsKey(NaraSourcePayloadType.BASE_AMOUNT)) {
            "BASE_AMOUNT 원문 Job 최종 실패 handler가 등록되지 않았습니다."
        }
    }

    /** handler가 등록된 종류만 부가 상태를 확정하고, 미등록 종류는 기존 흐름을 유지한다. */
    fun handleIfPresent(context: NaraSourcePayloadJobTerminalFailureContext) {
        handlersByType[context.payloadType]?.handle(context)
    }
}

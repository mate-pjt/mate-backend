package kr.co.mate.mate_api.application.service.nara.sourcepayloadjob

import kr.co.mate.mate_api.domain.nara.entity.enums.NaraSourcePayloadType
import org.springframework.stereotype.Component

/**
 * 현재 지원하는 원문 처리 종류마다 handler가 정확히 하나 등록됐는지 시작 시 검증한다.
 */
@Component
class NaraSourcePayloadJobHandlerRegistry(
    handlers: List<NaraSourcePayloadJobHandler>,
    policyRegistry: NaraSourcePayloadJobPolicyRegistry,
) {
    private val handlersByType: Map<NaraSourcePayloadType, NaraSourcePayloadJobHandler>

    init {
        val duplicatedTypes =
            handlers
                .groupingBy { it.payloadType }
                .eachCount()
                .filterValues { count -> count != 1 }
                .keys
        require(duplicatedTypes.isEmpty()) {
            "나라장터 원문 처리 Job handler가 중복 등록됐습니다. payloadTypes=$duplicatedTypes"
        }

        handlersByType = handlers.associateBy { it.payloadType }
        val missingTypes = policyRegistry.supportedPayloadTypes - handlersByType.keys
        require(missingTypes.isEmpty()) {
            "지원 중인 나라장터 원문 처리 Job handler가 등록되지 않았습니다. payloadTypes=$missingTypes"
        }
    }

    /** 선점한 Job 종류를 처리하는 유일한 handler를 반환한다. */
    fun get(payloadType: NaraSourcePayloadType): NaraSourcePayloadJobHandler =
        requireNotNull(handlersByType[payloadType]) {
            "나라장터 원문 처리 Job handler를 찾을 수 없습니다. payloadType=$payloadType"
        }
}

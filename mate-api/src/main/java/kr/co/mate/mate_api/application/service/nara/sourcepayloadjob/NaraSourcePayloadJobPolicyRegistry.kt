package kr.co.mate.mate_api.application.service.nara.sourcepayloadjob

import kr.co.mate.mate_api.domain.nara.entity.enums.NaraSourcePayloadType
import org.springframework.stereotype.Component

/**
 * 지원하는 원문 처리 종류마다 정책이 정확히 하나 등록됐는지 애플리케이션 시작 시 검증한다.
 */
@Component
class NaraSourcePayloadJobPolicyRegistry(
    policies: List<NaraSourcePayloadJobPolicy>,
) {
    private val policiesByType: Map<NaraSourcePayloadType, NaraSourcePayloadJobPolicy>
    val supportedPayloadTypes: Set<NaraSourcePayloadType> = NaraSourcePayloadJobSupport.payloadTypes

    init {
        val duplicatedTypes =
            policies
                .groupingBy { it.payloadType }
                .eachCount()
                .filterValues { count -> count != 1 }
                .keys
        require(duplicatedTypes.isEmpty()) {
            "나라장터 원문 처리 Job 정책이 중복 등록됐습니다. payloadTypes=$duplicatedTypes"
        }

        policiesByType = policies.associateBy { it.payloadType }
        val missingTypes = supportedPayloadTypes - policiesByType.keys
        require(missingTypes.isEmpty()) {
            "지원 중인 나라장터 원문 처리 Job 정책이 등록되지 않았습니다. payloadTypes=$missingTypes"
        }
    }

    /** 원문 처리 종류에 등록된 유일한 정책을 반환한다. */
    fun get(payloadType: NaraSourcePayloadType): NaraSourcePayloadJobPolicy =
        requireNotNull(policiesByType[payloadType]) {
            "나라장터 원문 처리 Job 정책을 찾을 수 없습니다. payloadType=$payloadType"
        }
}

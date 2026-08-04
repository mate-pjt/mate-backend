package kr.co.mate.mate_api.application.service.nara.sourcepayloadjob

import kr.co.mate.mate_api.domain.nara.entity.enums.NaraSourcePayloadType

/** 특정 원문 종류가 Job 최종 실패와 함께 확정해야 하는 부가 상태를 처리한다. */
interface NaraSourcePayloadJobTerminalFailureHandler {
    val payloadType: NaraSourcePayloadType

    fun handle(context: NaraSourcePayloadJobTerminalFailureContext)
}

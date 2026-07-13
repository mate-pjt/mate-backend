package kr.co.mate.mate_api.application.service.nara.sourcepayloadjob

import kr.co.mate.mate_api.domain.nara.entity.enums.NaraSourcePayloadType

/**
 * 긴 transaction 밖에서 계산한 나라장터 원문 JSON 처리 결과다.
 *
 * handler는 이 값을 만든 뒤 짧은 결과 확정 transaction에서 도메인 결과와 Job 상태를 함께 저장한다.
 */
interface NaraSourcePayloadJobPreparedResult {
    val payloadType: NaraSourcePayloadType
}

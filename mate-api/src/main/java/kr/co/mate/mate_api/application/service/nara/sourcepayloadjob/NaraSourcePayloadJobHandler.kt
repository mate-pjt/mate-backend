package kr.co.mate.mate_api.application.service.nara.sourcepayloadjob

import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.result.NaraSourcePayloadJobClaimResult
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraSourcePayloadType

/**
 * 원문 처리 종류별 계산과 결과 확정을 담당하는 handler 계약이다.
 */
interface NaraSourcePayloadJobHandler {
    val payloadType: NaraSourcePayloadType

    /** 긴 transaction 없이 원문을 읽고 파싱·조회·매칭해 저장할 결과를 준비한다. */
    fun prepare(claim: NaraSourcePayloadJobClaimResult): NaraSourcePayloadJobPreparedResult

    /** 현재 token이 유효할 때만 도메인 결과와 Job 완료를 같은 transaction에서 확정한다. */
    fun finalize(
        claim: NaraSourcePayloadJobClaimResult,
        preparedResult: NaraSourcePayloadJobPreparedResult,
    ): Boolean
}

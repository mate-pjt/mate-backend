package kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob

import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.query.NaraSourcePayloadJobReadinessQuery
import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.result.NaraSourcePayloadJobReadinessResult

/**
 * 하나의 수집 실행에 연결된 나라장터 원문 처리 Job 상태를 집계하는 출력 포트다.
 */
fun interface NaraSourcePayloadJobReadinessPort {
    /** 수집 실행과 작업 종류가 같은 활성 Job의 상태 및 실패 item 수를 한 번에 집계한다. */
    fun findReadiness(query: NaraSourcePayloadJobReadinessQuery): NaraSourcePayloadJobReadinessResult
}

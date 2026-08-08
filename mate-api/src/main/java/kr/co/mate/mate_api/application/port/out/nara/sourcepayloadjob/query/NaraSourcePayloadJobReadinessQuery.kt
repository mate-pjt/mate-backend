package kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.query

import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperation
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraBidNoticeQueryType

/**
 * 특정 수집 실행 작업의 원문 처리 완료 여부를 조회할 때 사용하는 조건이다.
 */
data class NaraSourcePayloadJobReadinessQuery(
    val collectionRunId: Long,
    val collectionOperation: NaraCollectionRunOperation,
    val queryType: NaraBidNoticeQueryType? = null,
)

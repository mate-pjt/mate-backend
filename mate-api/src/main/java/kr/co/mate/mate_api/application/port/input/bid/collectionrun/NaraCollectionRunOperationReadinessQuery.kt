package kr.co.mate.mate_api.application.port.input.bid.collectionrun

import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperation

/** 나라장터 수집 실행의 작업 완료 준비 상태를 조회하는 조건이다. */
data class NaraCollectionRunOperationReadinessQuery(
    val collectionRunId: Long,
    val operation: NaraCollectionRunOperation,
)

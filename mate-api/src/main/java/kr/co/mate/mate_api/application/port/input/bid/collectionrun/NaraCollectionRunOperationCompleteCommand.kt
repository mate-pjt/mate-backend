package kr.co.mate.mate_api.application.port.input.bid.collectionrun

import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeWriteOwnership
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperation

/**
 * Airflow가 수집 실행 안의 특정 작업 완료를 알릴 때 application service로 넘기는 값이다.
 */
data class NaraCollectionRunOperationCompleteCommand(
    val collectionRunId: Long,
    val operation: NaraCollectionRunOperation,
    val rangeOwnership: NaraRangeWriteOwnership? = null,
)

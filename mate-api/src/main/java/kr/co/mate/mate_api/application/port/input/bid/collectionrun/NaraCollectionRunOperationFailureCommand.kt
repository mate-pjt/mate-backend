package kr.co.mate.mate_api.application.port.input.bid.collectionrun

import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeWriteOwnership
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperation

/** Airflow가 수집 작업의 최종 실패를 안전한 코드와 요약으로 전달하는 값이다. */
data class NaraCollectionRunOperationFailureCommand(
    val collectionRunId: Long,
    val operation: NaraCollectionRunOperation,
    val errorCode: String,
    val errorMessage: String,
    val rangeOwnership: NaraRangeWriteOwnership? = null,
)

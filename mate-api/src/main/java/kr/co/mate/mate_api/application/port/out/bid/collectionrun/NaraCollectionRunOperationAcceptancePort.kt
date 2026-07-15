package kr.co.mate.mate_api.application.port.out.bid.collectionrun

import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperation
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperationStatus

/** Collection Run 원문 접수와 완료가 같은 행 잠금 순서로 직렬화되도록 operation 상태를 잠가 조회한다. */
fun interface NaraCollectionRunOperationAcceptancePort {
    fun lockForPayloadIngestion(
        collectionRunId: Long,
        operation: NaraCollectionRunOperation,
    ): NaraCollectionRunOperationStatus
}

package kr.co.mate.mate_api.domain.bid.service

import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperation

/** 수집 실행 안에서 선행 실패가 영향을 미치는 작업 순서를 명시적으로 관리한다. */
object NaraCollectionRunOperationSequence {
    private val orderedOperations =
        listOf(
            NaraCollectionRunOperation.BID_NOTICE_LIST,
            NaraCollectionRunOperation.LICENSE_LIMIT,
            NaraCollectionRunOperation.PARTICIPATION_REGION,
            NaraCollectionRunOperation.BASE_AMOUNT,
        )

    fun predecessorsOf(operation: NaraCollectionRunOperation): Set<NaraCollectionRunOperation> =
        orderedOperations.takeWhile { it != operation }.toSet()

    fun successorsOf(operation: NaraCollectionRunOperation): Set<NaraCollectionRunOperation> =
        orderedOperations.dropWhile { it != operation }.drop(1).toSet()

    fun orderedRegistered(registered: Set<NaraCollectionRunOperation>): List<NaraCollectionRunOperation> =
        orderedOperations.filter { it in registered }
}

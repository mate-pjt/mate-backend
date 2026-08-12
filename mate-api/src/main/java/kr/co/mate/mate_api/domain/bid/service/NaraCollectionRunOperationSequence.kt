package kr.co.mate.mate_api.domain.bid.service

import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperation

/** 수집 실행 안에서 선행 실패가 영향을 미치는 작업 순서를 명시적으로 관리한다. */
object NaraCollectionRunOperationSequence {
    private val stableOrder =
        listOf(
            NaraCollectionRunOperation.BID_NOTICE_LIST,
            NaraCollectionRunOperation.LICENSE_LIMIT,
            NaraCollectionRunOperation.PARTICIPATION_REGION,
            NaraCollectionRunOperation.PURCHASE_ITEM,
            NaraCollectionRunOperation.BASE_AMOUNT,
            NaraCollectionRunOperation.BID_RESULT,
        )

    private val directPredecessors =
        mapOf(
            NaraCollectionRunOperation.BID_NOTICE_LIST to emptySet(),
            NaraCollectionRunOperation.LICENSE_LIMIT to setOf(NaraCollectionRunOperation.BID_NOTICE_LIST),
            NaraCollectionRunOperation.PARTICIPATION_REGION to setOf(NaraCollectionRunOperation.BID_NOTICE_LIST),
            NaraCollectionRunOperation.PURCHASE_ITEM to setOf(NaraCollectionRunOperation.BID_NOTICE_LIST),
            NaraCollectionRunOperation.BASE_AMOUNT to setOf(NaraCollectionRunOperation.BID_NOTICE_LIST),
            NaraCollectionRunOperation.BID_RESULT to emptySet(),
        )

    fun predecessorsOf(operation: NaraCollectionRunOperation): Set<NaraCollectionRunOperation> = directPredecessors.getValue(operation)

    fun successorsOf(operation: NaraCollectionRunOperation): Set<NaraCollectionRunOperation> =
        directPredecessors.filterValues { operation in it }.keys

    fun orderedRegistered(registered: Set<NaraCollectionRunOperation>): List<NaraCollectionRunOperation> =
        stableOrder.filter { it in registered }
}

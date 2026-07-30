package kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.result

import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperation
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraSourcePayloadJobStatus

/** stale 수동 요청 정합화에 필요한 잠긴 공통 Job의 최소 상태와 처리 건수다. */
data class NaraSourcePayloadJobStateResult(
    val jobId: Long,
    val status: NaraSourcePayloadJobStatus,
    val collectionRunId: Long?,
    val collectionOperation: NaraCollectionRunOperation?,
    val itemCount: Int,
    val succeededItemCount: Int,
    val failedItemCount: Int,
    val excludedItemCount: Int,
    val errorMessage: String?,
)

package kr.co.mate.mate_api.application.port.input.bid.collectionrun

import kr.co.mate.mate_api.application.port.input.bid.collectioncoverage.NaraCollectionCoveragePlanResult
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperation
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperationStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunStatus

/**
 * 나라장터 수집 실행 묶음 생성 결과다.
 */
data class NaraCollectionRunCreateResult(
    val collectionRunId: Long,
    val collectionRunKey: String,
    val status: NaraCollectionRunStatus,
    val operations: List<NaraCollectionRunOperationResult>,
    val duplicate: Boolean,
    val coveragePlan: NaraCollectionCoveragePlanResult? = null,
)

/**
 * 수집 실행 묶음 안에 등록된 개별 작업 상태다.
 */
data class NaraCollectionRunOperationResult(
    val operation: NaraCollectionRunOperation,
    val status: NaraCollectionRunOperationStatus,
)

package kr.co.mate.mate_api.application.port.out.bid.collectionrun.result

import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperation

/** DB에서 조회한 수집 실행 작업과 활성 기준 공고 수다. */
data class NaraCollectionRunOperationReadinessContext(
    val collectionRunId: Long,
    val operation: NaraCollectionRunOperation,
    val noticeCount: Long,
)

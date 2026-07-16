package kr.co.mate.mate_api.application.port.out.bid.collectionrun

import kr.co.mate.mate_api.application.port.out.bid.collectionrun.result.NaraCollectionRunOperationReadinessContext
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperation

/** 완료 준비 상태 계산에 필요한 수집 실행과 기준 공고 정보를 조회하는 출력 포트다. */
fun interface NaraCollectionRunOperationReadinessContextPort {
    /** 활성 수집 실행에 작업이 등록되어 있으면 기준 공고 수와 함께 반환한다. */
    fun findContext(
        collectionRunId: Long,
        operation: NaraCollectionRunOperation,
    ): NaraCollectionRunOperationReadinessContext?
}

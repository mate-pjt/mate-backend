package kr.co.mate.mate_api.application.port.out.bid.licenselimit

import kr.co.mate.mate_api.application.port.out.bid.licenselimit.query.BidNoticeLicenseLimitCollectionTargetReadQuery
import kr.co.mate.mate_api.application.port.out.bid.licenselimit.result.BidNoticeLicenseLimitCollectionTargetReadResult

/**
 * 저장된 공고와 면허제한 수집 상태를 기준으로 다음 수집 대상 공고를 조회하는 persistence port다.
 */
interface BidNoticeLicenseLimitCollectionTargetPort {
    /**
     * Airflow가 나라장터 면허제한 API를 호출해야 할 공고 목록을 조회한다.
     */
    fun findTargets(query: BidNoticeLicenseLimitCollectionTargetReadQuery): BidNoticeLicenseLimitCollectionTargetReadResult
}

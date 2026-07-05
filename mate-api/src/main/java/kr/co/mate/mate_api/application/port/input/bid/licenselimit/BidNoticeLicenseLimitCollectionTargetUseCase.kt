package kr.co.mate.mate_api.application.port.input.bid.licenselimit

/**
 * Airflow가 면허제한 API를 호출할 대상 공고 목록을 조회하는 application 진입점이다.
 */
interface BidNoticeLicenseLimitCollectionTargetUseCase {
    /**
     * 저장된 공고와 면허제한 수집 상태를 기준으로 다음 수집 대상 공고를 고른다.
     */
    fun getTargets(query: BidNoticeLicenseLimitCollectionTargetQuery): BidNoticeLicenseLimitCollectionTargetResult
}

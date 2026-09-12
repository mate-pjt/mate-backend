package kr.co.mate.mate_api.application.port.input.bid.licenselimit

/**
 * 면허제한 source payload ingest를 담당하는 application 진입점이다.
 *
 * Airflow가 전달한 나라장터 면허제한 원문 JSON을 snapshot으로 저장하고,
 * commit 이후 공통 worker가 공고 면허제한 구조와 검색용 업종 인덱스로 정규화한다.
 */
interface BidNoticeLicenseLimitSourcePayloadIngestionUseCase {
    /**
     * 같은 requestKey의 원문 접수 결과를 복원하거나 새 job과 원문을 원자 저장한다.
     * @param command 원문 및 실제 run, bound일 때 원래 rangeOwnership다.
     * @return 저장된 원문/job과 중복 여부이며 정규화 완료를 의미하지 않는다.
     * @throws kr.co.mate.mate_api.global.exception.MateException bound owner 누락·만료·원문 연계 충돌은 저장을 취소한다.
     */
    fun ingest(command: BidNoticeLicenseLimitSourcePayloadIngestCommand): BidNoticeLicenseLimitSourcePayloadIngestResult
}

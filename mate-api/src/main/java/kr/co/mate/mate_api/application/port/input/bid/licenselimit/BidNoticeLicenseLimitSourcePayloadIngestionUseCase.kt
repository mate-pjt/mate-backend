package kr.co.mate.mate_api.application.port.input.bid.licenselimit

/**
 * 면허제한 source payload ingest를 담당하는 application 진입점이다.
 *
 * Airflow가 전달한 나라장터 면허제한 원문 JSON을 snapshot으로 저장하고,
 * 같은 요청 안에서 공고 면허제한 구조와 검색용 업종 인덱스로 정규화한다.
 */
interface BidNoticeLicenseLimitSourcePayloadIngestionUseCase {
    /**
     * 면허제한 원문을 저장하고 즉시 정규화한다.
     */
    fun ingest(command: BidNoticeLicenseLimitSourcePayloadIngestCommand): BidNoticeLicenseLimitSourcePayloadIngestResult
}

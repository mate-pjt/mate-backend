package kr.co.mate.mate_api.application.port.input.industry.sourcepayload

/**
 * 업종 마스터 원문 ingest를 담당하는 application 진입점이다.
 *
 * Airflow가 전달한 나라장터 원문 JSON을 snapshot으로 저장하고, 같은 요청 안에서 업종 마스터로 정규화한다.
 */
interface IndustrySourcePayloadIngestionUseCase {
    /**
     * 업종 마스터 원문을 저장하고 즉시 정규화한다.
     */
    fun ingest(command: IndustrySourcePayloadIngestCommand): IndustrySourcePayloadIngestResult
}

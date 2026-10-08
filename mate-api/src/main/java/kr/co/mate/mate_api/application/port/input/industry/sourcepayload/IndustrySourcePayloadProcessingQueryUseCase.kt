package kr.co.mate.mate_api.application.port.input.industry.sourcepayload

/** 업종 처리 결과와 지정 시도의 오류 위치를 조회한다. */
interface IndustrySourcePayloadProcessingQueryUseCase {
    /**
     * 한 원문의 현재 시도 결과를 반환한다.
     * @param sourcePayloadId 양수 원문 ID
     * @return 과거 성과 미상과 실제 0건을 구분한 상태
     * @throws kr.co.mate.mate_api.global.exception.MateException 양수가 아니면 I004, 원문이 없으면 I007
     */
    fun get(sourcePayloadId: Long): IndustrySourcePayloadProcessingResult

    /**
     * 실제 원문에 속한 시도의 오류 위치만 반환한다.
     * @param sourcePayloadId 원문 ID
     * @param processingJobId 과거 또는 현재 시도 ID
     * @param afterFailureId 양수 cursor. null이면 처음부터다.
     * @param size 1..200 조회 수
     * @return id 순 목록과 다음 cursor
     * @throws kr.co.mate.mate_api.global.exception.MateException 다른 원문의 시도는 I008, 범위 오류는 I004
     */
    fun failures(
        sourcePayloadId: Long,
        processingJobId: Long,
        afterFailureId: Long?,
        size: Int,
    ): IndustrySourcePayloadFailuresResult
}

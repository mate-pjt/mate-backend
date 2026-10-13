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
     * @param validationRevision null은 지정 시도의 worker 실패만 조회한다.
     * 비음수 값은 현재 회차 v3 최종 검산 및 현재 선택 Job에 일치해야 한다.
     * @return id 순 목록과 다음 cursor
     * @throws kr.co.mate.mate_api.global.exception.MateException 원문 없음 I007, 다른 원문의 시도 I008,
     * 형식·범위·run 없음·v2 검산 I004, 이전/다른 검산 번호 또는 과거 Job 선택 I011.
     */
    fun failures(
        sourcePayloadId: Long,
        processingJobId: Long,
        afterFailureId: Long?,
        size: Int,
        validationRevision: Long? = null,
    ): IndustrySourcePayloadFailuresResult
}

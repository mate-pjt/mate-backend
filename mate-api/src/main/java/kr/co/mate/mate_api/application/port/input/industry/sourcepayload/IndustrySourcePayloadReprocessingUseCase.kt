package kr.co.mate.mate_api.application.port.input.industry.sourcepayload

/** 종료된 업종 원문을 새 Job으로 명시 복구한다. 과거 Job·오류·원문은 유지한다. */
interface IndustrySourcePayloadReprocessingUseCase {
    /**
     * 같은 key/이전 Job 요청은 기존 새 시도를 반환하고 다른 key 경쟁은 한 후속 시도만 허용한다.
     * @param command 원문과 예상 현재 Job, 복구 멱등 key
     * @return 새 또는 이미 만들어진 시도. duplicate는 기존 시도를 반환했음을 뜻한다.
     * @throws kr.co.mate.mate_api.global.exception.MateException 미존재, current 충돌, 비종료/성공/게시 완료 또는 legacy 근거 불명은 거절한다.
     */
    fun reprocess(command: IndustrySourcePayloadReprocessCommand): IndustrySourcePayloadReprocessResult
}

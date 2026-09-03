package kr.co.mate.mate_api.application.service.nara.sourcepayloadjob

import kr.co.mate.mate_api.domain.nara.entity.enums.NaraSourcePayloadType

/** 원문 처리가 최종 실패할 때 그 원문 종류에 딸린 추가 상태도 함께 확정한다. */
interface NaraSourcePayloadJobTerminalFailureHandler {
    val payloadType: NaraSourcePayloadType

    /**
     * 최종 실패한 원문 처리 작업이 요청한 원문과 연결됐는지 확인하고, 한 작업 단위에서 원문 종류별 실패 상태를 저장한다.
     *
     * @param context 실패한 원문 처리 작업의 종류, 요청 ID, 수집 실행 ID, 외부에 노출해도 되는 오류 정보와 실패 시각
     */
    fun handle(context: NaraSourcePayloadJobTerminalFailureContext)
}

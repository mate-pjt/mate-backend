package kr.co.mate.mate_api.application.port.out.industry.sourcepayload

import kr.co.mate.mate_api.application.port.out.industry.sourcepayload.command.IndustrySourcePayloadInsertCommand
import kr.co.mate.mate_api.application.port.out.industry.sourcepayload.command.IndustrySourcePayloadMarkFailedCommand
import kr.co.mate.mate_api.application.port.out.industry.sourcepayload.command.IndustrySourcePayloadMarkProcessedCommand
import kr.co.mate.mate_api.application.port.out.industry.sourcepayload.result.IndustrySourcePayloadResult

/**
 * 업종 원문 snapshot 저장과 처리 상태 변경을 담당하는 persistence port다.
 *
 * application service는 이 port를 통해 requestKey 멱등 저장, 성공 처리, 실패 처리를 요청한다.
 */
interface IndustrySourcePayloadPort {
    /**
     * 같은 requestKey가 없으면 새 snapshot을 저장하고, 이미 있으면 기존 snapshot을 반환한다.
     */
    fun insertIfAbsent(command: IndustrySourcePayloadInsertCommand): IndustrySourcePayloadResult

    /**
     * requestKey로 저장된 업종 원문 snapshot을 조회한다.
     */
    fun findByRequestKey(requestKey: String): IndustrySourcePayloadResult?

    /**
     * 업종 원문 snapshot을 정규화 성공 상태로 갱신한다.
     */
    fun markProcessed(command: IndustrySourcePayloadMarkProcessedCommand): IndustrySourcePayloadResult

    /**
     * 업종 원문 snapshot을 정규화 실패 상태로 갱신한다.
     */
    fun markFailed(command: IndustrySourcePayloadMarkFailedCommand): IndustrySourcePayloadResult
}

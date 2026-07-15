package kr.co.mate.mate_api.application.port.out.bid.licenselimit

import kr.co.mate.mate_api.application.port.out.bid.licenselimit.command.BidNoticeLicenseLimitNormalizeCommand
import kr.co.mate.mate_api.application.port.out.bid.licenselimit.command.BidNoticeLicenseLimitSourcePayloadInsertCommand
import kr.co.mate.mate_api.application.port.out.bid.licenselimit.result.BidNoticeLicenseLimitNormalizeResult
import kr.co.mate.mate_api.application.port.out.bid.licenselimit.result.BidNoticeLicenseLimitSourcePayloadResult

/**
 * 면허제한 원문 보존과 정규화 DB 쓰기를 담당하는 persistence port다.
 *
 * application service는 이 port만 알고, jOOQ record나 SQL upsert 방식은 adapter 안에 숨긴다.
 */
interface BidNoticeLicenseLimitSourcePayloadPort {
    /**
     * 같은 requestKey가 없으면 새 snapshot을 저장하고, 이미 있으면 기존 snapshot을 반환한다.
     */
    fun insert(command: BidNoticeLicenseLimitSourcePayloadInsertCommand): BidNoticeLicenseLimitSourcePayloadResult

    /** 공통 처리 Job ID로 연결된 면허제한 원문을 조회한다. */
    fun findByProcessingJobId(processingJobId: Long): BidNoticeLicenseLimitSourcePayloadResult?

    /**
     * 면허제한 파싱 결과를 그룹, 요건, 허용업종, 검색 인덱스, 실패 기록으로 저장한다.
     */
    fun normalize(command: BidNoticeLicenseLimitNormalizeCommand): BidNoticeLicenseLimitNormalizeResult
}

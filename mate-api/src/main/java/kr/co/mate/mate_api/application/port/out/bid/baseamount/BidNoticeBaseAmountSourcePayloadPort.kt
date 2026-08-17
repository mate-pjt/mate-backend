package kr.co.mate.mate_api.application.port.out.bid.baseamount

import kr.co.mate.mate_api.application.port.out.bid.baseamount.command.BidNoticeBaseAmountSourcePayloadInsertCommand
import kr.co.mate.mate_api.application.port.out.bid.baseamount.result.BidNoticeAValueComponentDefinitionResult
import kr.co.mate.mate_api.application.port.out.bid.baseamount.result.BidNoticeBaseAmountSourcePayloadResult

/** 기초금액 원문 보존·조회와 승인된 A 구성항목 정의 조회를 담당한다. */
interface BidNoticeBaseAmountSourcePayloadPort {
    /** 수신한 원문과 공통 processing Job 연결을 멱등 저장한다. */
    fun insert(command: BidNoticeBaseAmountSourcePayloadInsertCommand): BidNoticeBaseAmountSourcePayloadResult

    /** processing Job에 연결된 활성 기초금액 원문을 조회한다. */
    fun findByProcessingJobId(processingJobId: Long): BidNoticeBaseAmountSourcePayloadResult?

    /** 현재 시각에 승인된 A 구성항목 정의를 조회한다. */
    fun findComponentDefinitions(): List<BidNoticeAValueComponentDefinitionResult>
}

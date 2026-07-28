package kr.co.mate.mate_api.application.port.out.bid.baseamount

import kr.co.mate.mate_api.application.port.out.bid.baseamount.command.BidNoticeBaseAmountNormalizeCommand
import kr.co.mate.mate_api.application.port.out.bid.baseamount.command.BidNoticeBaseAmountSourcePayloadInsertCommand
import kr.co.mate.mate_api.application.port.out.bid.baseamount.result.BidNoticeAValueComponentDefinitionResult
import kr.co.mate.mate_api.application.port.out.bid.baseamount.result.BidNoticeBaseAmountNormalizeResult
import kr.co.mate.mate_api.application.port.out.bid.baseamount.result.BidNoticeBaseAmountSourcePayloadResult

/** 기초금액 원문 보존, component 정의 조회와 정규화 쓰기를 담당한다. */
interface BidNoticeBaseAmountSourcePayloadPort {
    fun insert(command: BidNoticeBaseAmountSourcePayloadInsertCommand): BidNoticeBaseAmountSourcePayloadResult

    fun findByProcessingJobId(processingJobId: Long): BidNoticeBaseAmountSourcePayloadResult?

    fun findComponentDefinitions(): List<BidNoticeAValueComponentDefinitionResult>

    fun normalize(command: BidNoticeBaseAmountNormalizeCommand): BidNoticeBaseAmountNormalizeResult
}

package kr.co.mate.mate_api.application.port.out.bid.participationregion

import kr.co.mate.mate_api.application.port.out.bid.participationregion.command.BidNoticeParticipationRegionNormalizeCommand
import kr.co.mate.mate_api.application.port.out.bid.participationregion.command.BidNoticeParticipationRegionSourcePayloadInsertCommand
import kr.co.mate.mate_api.application.port.out.bid.participationregion.result.BidNoticeParticipationRegionNormalizeResult
import kr.co.mate.mate_api.application.port.out.bid.participationregion.result.BidNoticeParticipationRegionSourcePayloadResult

/**
 * 참가가능지역 원문 JSON 저장 데이터와 정규화 row를 저장하는 persistence port다.
 */
interface BidNoticeParticipationRegionSourcePayloadPort {
    /** 공통 처리 Job과 연결된 참가가능지역 원문 JSON을 새로 저장한다. */
    fun insert(command: BidNoticeParticipationRegionSourcePayloadInsertCommand): BidNoticeParticipationRegionSourcePayloadResult

    /**
     * 저장 데이터 id로 참가가능지역 원문 JSON 저장 데이터를 조회한다.
     */
    fun findById(id: Long): BidNoticeParticipationRegionSourcePayloadResult?

    /** 공통 처리 Job ID로 연결된 참가가능지역 원문 JSON 저장 데이터를 조회한다. */
    fun findByProcessingJobId(processingJobId: Long): BidNoticeParticipationRegionSourcePayloadResult?

    /**
     * 파싱된 참가가능지역 item을 공고별 참가가능지역 row로 저장한다.
     */
    fun normalize(command: BidNoticeParticipationRegionNormalizeCommand): BidNoticeParticipationRegionNormalizeResult
}

package kr.co.mate.mate_api.application.port.out.bid.participationregion

import kr.co.mate.mate_api.application.port.out.bid.participationregion.command.BidNoticeParticipationRegionNormalizeCommand
import kr.co.mate.mate_api.application.port.out.bid.participationregion.command.BidNoticeParticipationRegionSourcePayloadInsertCommand
import kr.co.mate.mate_api.application.port.out.bid.participationregion.command.BidNoticeParticipationRegionSourcePayloadMarkFailedCommand
import kr.co.mate.mate_api.application.port.out.bid.participationregion.result.BidNoticeParticipationRegionNormalizeResult
import kr.co.mate.mate_api.application.port.out.bid.participationregion.result.BidNoticeParticipationRegionSourcePayloadResult

/**
 * 참가가능지역 원문 JSON 저장 데이터와 정규화 row를 저장하는 persistence port다.
 */
interface BidNoticeParticipationRegionSourcePayloadPort {
    /**
     * requestKey가 없으면 새로 저장하고, 이미 있으면 기존 row를 duplicate 결과로 반환한다.
     */
    fun insertIfAbsent(command: BidNoticeParticipationRegionSourcePayloadInsertCommand): BidNoticeParticipationRegionSourcePayloadResult

    /**
     * 저장 데이터 id로 참가가능지역 원문 JSON 저장 데이터를 조회한다.
     */
    fun findById(id: Long): BidNoticeParticipationRegionSourcePayloadResult?

    /**
     * 파싱된 참가가능지역 item을 공고별 참가가능지역 row로 저장한다.
     */
    fun normalize(command: BidNoticeParticipationRegionNormalizeCommand): BidNoticeParticipationRegionNormalizeResult

    /**
     * 응답 envelope 오류처럼 item 단위 처리가 불가능한 실패를 기록한다.
     */
    fun markBatchFailed(
        command: BidNoticeParticipationRegionSourcePayloadMarkFailedCommand,
    ): BidNoticeParticipationRegionSourcePayloadResult
}

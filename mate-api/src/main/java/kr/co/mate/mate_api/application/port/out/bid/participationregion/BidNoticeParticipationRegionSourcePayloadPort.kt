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
     * 원문별 정규화 집합을 보존하고 공고별 참가가능지역과 실패 기록을 함께 저장한다.
     * 동일 원문의 같은 성공·실패 항목 재호출은 최초 기록과 다른 원문의 공고별 행을 변경하지 않는다.
     * 처리 건수 또는 성공·실패 항목 의미가 달라진 재호출은 전체 저장을 거절한다.
     *
     * @param command 저장 원문에 대한 파싱·지역 매칭 결과와 항목 수. 범위 밖 항목 수는 원문 건수에 남는다.
     * @return 이번 정규화의 성공·실패 건수. 성공 0건 자체는 수집 성공이나 지역 제한 없음을 뜻하지 않는다.
     * @throws kr.co.mate.mate_api.global.exception.MateException 같은 원문의 기존 정규화 기록과 입력 의미가 다른 경우
     */
    fun normalize(command: BidNoticeParticipationRegionNormalizeCommand): BidNoticeParticipationRegionNormalizeResult
}

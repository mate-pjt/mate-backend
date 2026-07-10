package kr.co.mate.mate_api.application.service.bid.participationregion

import kr.co.mate.mate_api.application.port.out.bid.participationregion.BidNoticeParticipationRegionSourcePayloadPort
import kr.co.mate.mate_api.application.port.out.bid.participationregion.command.BidNoticeParticipationRegionNormalizeCommand
import kr.co.mate.mate_api.application.port.out.bid.participationregion.command.BidNoticeParticipationRegionSourcePayloadMarkFailedCommand
import kr.co.mate.mate_api.application.port.out.bid.participationregion.result.BidNoticeParticipationRegionNormalizeResult
import kr.co.mate.mate_api.application.port.out.bid.participationregion.result.BidNoticeParticipationRegionSourcePayloadResult
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/**
 * 참가가능지역 정규화 결과를 짧은 transaction 안에서 DB에 반영하는 writer service다.
 *
 * transaction 경계를 application service 계층에 두기 위해 persistence adapter에는 transaction을 두지 않는다.
 */
@Service
class BidNoticeParticipationRegionSourcePayloadWriter(
    private val sourcePayloadPort: BidNoticeParticipationRegionSourcePayloadPort,
) {
    /**
     * item 단위 파싱/매칭 결과를 참가가능지역 테이블과 실패 테이블에 함께 반영한다.
     */
    @Transactional
    fun normalize(command: BidNoticeParticipationRegionNormalizeCommand): BidNoticeParticipationRegionNormalizeResult =
        sourcePayloadPort.normalize(command)

    /**
     * 응답 envelope 오류처럼 전체 실패로 봐야 하는 결과를 저장한다.
     */
    @Transactional
    fun markBatchFailed(
        command: BidNoticeParticipationRegionSourcePayloadMarkFailedCommand,
    ): BidNoticeParticipationRegionSourcePayloadResult = sourcePayloadPort.markBatchFailed(command)
}

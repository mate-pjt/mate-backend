package kr.co.mate.mate_api.application.port.out.bid.collectioncoverage

import kr.co.mate.mate_api.application.port.input.bid.bidnoticelist.BidNoticeListSourcePayloadIngestCommand
import kr.co.mate.mate_api.domain.bid.collectioncoverage.NaraCollectionCoveragePageMetadata

/** 원문 해석과 DB 쓰기 transaction을 분리하는 preparation 경계다. */
interface NaraCollectionCoveragePreparationPort {
    /**
     * 원문 요청·응답에서 typed 페이지 증거를 추출한다.
     * @param command 아직 수락하지 않은 목록 원문 입력이다.
     * @return 파싱 실패도 bounded invalidReason으로 표현한다. standalone 원문은 null이다.
     * @throws kr.co.mate.mate_api.global.exception.MateException 원문 준비의 깊이·노드·크기 한도를 넘으면 NCC006으로 수락 전에 거절한다.
     */
    fun prepare(command: BidNoticeListSourcePayloadIngestCommand): NaraCollectionCoveragePageMetadata?
}

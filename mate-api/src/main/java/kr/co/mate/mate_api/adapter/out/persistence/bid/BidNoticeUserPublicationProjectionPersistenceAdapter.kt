package kr.co.mate.mate_api.adapter.out.persistence.bid

import kr.co.mate.mate_api.application.port.out.bid.publication.BidNoticeUserPublicationFact
import kr.co.mate.mate_api.application.port.out.bid.publication.BidNoticeUserPublicationProjectionPort
import org.springframework.stereotype.Repository
import org.springframework.transaction.annotation.Transactional

/** 검증을 마친 최초 수집 시각과 사용자 공개 상태를 한 작업 단위로 데이터베이스에 저장한다. */
@Repository
class BidNoticeUserPublicationProjectionPersistenceAdapter internal constructor(
    private val store: BidNoticeUserPublicationStore,
) : BidNoticeUserPublicationProjectionPort {
    /**
     * 앞 단계에서 실제 수집이 끝났다고 확인한 기록을 공고별로 잠근 뒤 한 번에 반영한다.
     *
     * @param facts 공고별 필수 수집이 실제로 끝났음을 확인한 기록 목록
     * @return 입력 공고 중 이번 처리 뒤 사용자에게 공개 중인 공고 ID
     */
    @Transactional
    override fun project(facts: List<BidNoticeUserPublicationFact>): Set<Long> = store.project(facts)
}

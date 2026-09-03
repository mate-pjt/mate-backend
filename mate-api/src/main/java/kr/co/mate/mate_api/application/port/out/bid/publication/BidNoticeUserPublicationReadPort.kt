package kr.co.mate.mate_api.application.port.out.bid.publication

/** 필수 수집별 세부 상태를 노출하지 않고 공고가 현재 사용자에게 공개됐는지만 확인한다. */
fun interface BidNoticeUserPublicationReadPort {
    /**
     * 활성 공고와 사용자 공개 사실이 모두 존재하는지 확인한다.
     *
     * @param bidNoticeId 사용자 공개 여부를 확인할 서버 내부 공고 ID
     * @return 공고가 삭제되지 않았고 사용자 공개 사실이 존재하면 true, 그 밖에는 false
     */
    fun isPublished(bidNoticeId: Long): Boolean
}

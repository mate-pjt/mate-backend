package kr.co.mate.mate_api.application.port.out.bid.adminnotice

import kr.co.mate.mate_api.application.port.out.bid.adminnotice.result.AdminBidNoticeFactsReadModel

/** 관리자 목록과 상세에 표시할 공고의 사용자 공개 여부와 현재 수집 상태를 조회한다. */
interface AdminBidNoticeFactsPort {
    /**
     * 요청한 여러 공고의 관리자 표시 정보를 한 번에 읽는다.
     *
     * @param bidNoticeIds 조회할 공고의 데이터베이스 ID 모음
     * @return 실제 존재하는 공고만 ID별로 묶은 결과. 요청값이 비어 있거나 해당 공고가 없으면 빈 결과
     */
    fun findByBidNoticeIds(bidNoticeIds: Set<Long>): Map<Long, AdminBidNoticeFactsReadModel>

    /**
     * 공고 한 건의 관리자 표시 정보를 읽는다.
     *
     * @param bidNoticeId 조회할 공고의 데이터베이스 ID
     * @return 공고가 있으면 사용자 공개 여부와 수집 상태, 없으면 null
     */
    fun findByBidNoticeId(bidNoticeId: Long): AdminBidNoticeFactsReadModel?
}

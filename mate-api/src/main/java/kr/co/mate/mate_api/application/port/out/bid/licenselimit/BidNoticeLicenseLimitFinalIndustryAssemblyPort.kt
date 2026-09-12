package kr.co.mate.mate_api.application.port.out.bid.licenselimit

import kr.co.mate.mate_api.application.port.out.bid.licenselimit.result.BidNoticeLicenseLimitFinalIndustry

/** 공고별로 선택된 업종 제한 원문 한 벌에서 게시 가능한 전체 최종 업종을 조립한다. */
interface BidNoticeLicenseLimitFinalIndustryAssemblyPort {
    /**
     * 공고별 단일 원문에서 전체 표시 업종을 조립한다.
     * @param sourcePayloadIdByNoticeId 공고별로 선택된 단일 원문
     * @return 공고별 표시 업종. 빈 목록은 조립 가능한 업종이 없음을 뜻한다.
     */
    fun read(sourcePayloadIdByNoticeId: Map<Long, Long>): Map<Long, List<BidNoticeLicenseLimitFinalIndustry>>

    /**
     * 게시에 선택된 모든 원문의 후보를 합친 뒤 중복과 표시 순서를 정한다.
     * @param sourcePayloadIdsByNoticeId 공고별 정확한 전체 선택 원문 집합
     * @return 공고별 전체 표시 업종. 빈 목록은 조립 가능한 업종이 없음을 뜻한다.
     * @throws IllegalArgumentException 선택 원문 집합이 비어 있는 경우
     */
    fun readSources(sourcePayloadIdsByNoticeId: Map<Long, Set<Long>>): Map<Long, List<BidNoticeLicenseLimitFinalIndustry>>
}

package kr.co.mate.mate_api.application.port.out.bid.licenselimit

import kr.co.mate.mate_api.application.port.out.bid.licenselimit.result.BidNoticeLicenseLimitFinalIndustry

/** 공고별로 선택된 업종 제한 원문 한 벌에서 게시 가능한 전체 최종 업종을 조립한다. */
interface BidNoticeLicenseLimitFinalIndustryAssemblyPort {
    fun read(sourcePayloadIdByNoticeId: Map<Long, Long>): Map<Long, List<BidNoticeLicenseLimitFinalIndustry>>
}

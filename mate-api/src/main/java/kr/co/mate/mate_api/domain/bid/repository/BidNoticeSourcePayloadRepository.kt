package kr.co.mate.mate_api.domain.bid.repository

import kr.co.mate.mate_api.domain.bid.entity.BidNoticeSourcePayload
import org.springframework.data.jpa.repository.JpaRepository

interface BidNoticeSourcePayloadRepository : JpaRepository<BidNoticeSourcePayload, Long> {
    fun findByRequestKey(requestKey: String): BidNoticeSourcePayload?

    fun existsByRequestKey(requestKey: String): Boolean
}

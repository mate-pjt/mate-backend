package kr.co.mate.mate_api.domain.bid.repository

import kr.co.mate.mate_api.domain.bid.entity.BidNotice

interface BidNoticeBulkRepository {
    fun bulkInsert(notices: List<BidNotice>)
}

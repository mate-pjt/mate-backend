package kr.co.mate.mate_api.domain.bid.repository;

import kr.co.mate.mate_api.domain.bid.entity.BidNotice;

import java.util.List;

public interface BidNoticeBulkRepository {
    
    void bulkInsert(List<BidNotice> notices);
}

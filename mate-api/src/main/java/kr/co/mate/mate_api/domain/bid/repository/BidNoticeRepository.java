package kr.co.mate.mate_api.domain.bid.repository;

import kr.co.mate.mate_api.domain.bid.entity.BidNotice;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface BidNoticeRepository extends JpaRepository<BidNotice, Long> {
    
    Optional<BidNotice> findByBidNtceNo(String bidNtceNo);
    
    List<BidNotice> findByBidNtceNoIn(List<String> bidNtceNos);
}

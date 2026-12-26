-- 개찰 결과 다시 확인이 공고마다 확인할 때가 된 기록 전부를 읽지 않고, 그 공고의 기록만 찾게 한다.
CREATE INDEX idx_bn_result_recheck_active_notice
    ON bid_notice_result_recheck_states (bid_notice_id)
    WHERE recheck_status = 'ACTIVE' AND deleted_at IS NULL;

-- 다시 확인할 필요가 없어진 공고만 담는다. 조건은 BidNoticeResultRecheckDueSelector.unavailableNoticeIds와 같아야 쓰인다.
CREATE INDEX idx_bid_notices_unavailable
    ON bid_notices (id)
    WHERE deleted_at IS NOT NULL OR status = 'CANCELLED';

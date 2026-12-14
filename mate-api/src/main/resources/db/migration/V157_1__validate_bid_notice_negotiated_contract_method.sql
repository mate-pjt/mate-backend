-- 제약 교체 잠금을 해제한 뒤 기존 공고와 개인 필터도 같은 조건으로 검사한다.
ALTER TABLE bid_notices
    VALIDATE CONSTRAINT chk_bid_notices_contract_method_detail_snapshot;

ALTER TABLE account_bid_notice_filters
    VALIDATE CONSTRAINT chk_account_bid_notice_filters_contract_methods;

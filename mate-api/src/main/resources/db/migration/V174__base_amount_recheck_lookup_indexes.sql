-- 기초금액을 아직 한 번도 확인하지 않은 공고만 담는다. 재확인 대상을 고를 때마다 필수 수집 확인 표 전체를 읽지 않게 한다.
-- 조건은 BidNoticeBaseAmountCollectionTargetPersistenceAdapter.firstAttemptPending과 같아야 쓰인다.
CREATE INDEX idx_bn_publication_base_amount_pending
    ON bid_notice_user_publication_requirements (bid_notice_id)
    WHERE requirement_type = 'BASE_AMOUNT' AND first_attempted_at IS NULL;

-- 기초금액 수집을 마칠 때 그 실행의 원문이 저장한 금액만 찾는다. 없으면 실행마다 기초금액 표 전체를 읽는다.
CREATE INDEX idx_bn_base_amount_source_payload
    ON bid_notice_base_amounts (source_payload_id)
    WHERE deleted_at IS NULL;

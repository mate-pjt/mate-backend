-- 공고 유형별 최신 게시일순으로 페이지 후보를 읽을 때 진행 상태도 함께 확인한다.
CREATE INDEX idx_bid_notices_type_published_id
    ON bid_notices (bid_type, notice_published_at DESC NULLS LAST, id DESC)
    INCLUDE (bid_begin_date, bid_end_date, status)
    WHERE deleted_at IS NULL;

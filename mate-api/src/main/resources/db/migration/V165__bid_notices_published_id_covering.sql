-- 유형을 지정하지 않은 전체 목록에서 게시일이 없는 공고를 뒤로 두고 공고 후보와 진행 상태를 읽는다.
CREATE INDEX idx_bid_notices_published_id_covering
    ON bid_notices (notice_published_at DESC NULLS LAST, id DESC)
    INCLUDE (bid_type, bid_begin_date, bid_end_date, status)
    WHERE deleted_at IS NULL;

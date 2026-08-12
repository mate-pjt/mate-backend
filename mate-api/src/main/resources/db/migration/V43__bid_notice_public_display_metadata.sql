ALTER TABLE bid_notices
    ADD COLUMN notice_published_at TIMESTAMPTZ,
    ADD COLUMN bid_qualification_registration_deadline_at TIMESTAMPTZ;

COMMENT ON COLUMN bid_notices.notice_published_at IS
    '나라장터가 공고를 게시한 시각(bidNtceDt). 수집·수정 시각과 다르다.';
COMMENT ON COLUMN bid_notices.bid_qualification_registration_deadline_at IS
    '나라장터 입찰참가자격등록 마감시각(bidQlfctRgstDt).';

CREATE INDEX idx_bid_notices_notice_published_at
    ON bid_notices (notice_published_at DESC, id DESC)
    WHERE deleted_at IS NULL;

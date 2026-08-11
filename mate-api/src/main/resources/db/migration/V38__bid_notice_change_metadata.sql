ALTER TABLE bid_notices
    ADD COLUMN notice_changed_at TIMESTAMPTZ,
    ADD COLUMN change_reason VARCHAR(4000);

COMMENT ON COLUMN bid_notices.notice_changed_at IS
    '나라장터가 제공한 사용자 표시용 공고 변경·취소 시각. 기술적 최신성 기준인 source_version_at과 구분한다.';

COMMENT ON COLUMN bid_notices.change_reason IS
    '나라장터가 제공한 변경·취소 사유 원문. Backend에서 추측하거나 요약하지 않는다.';

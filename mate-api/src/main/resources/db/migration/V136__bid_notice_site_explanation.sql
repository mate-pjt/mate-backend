-- 과거 공고의 기본 false는 원천 확인 결과가 아니므로 기존 행은 미확인으로 보존한다.
ALTER TABLE bid_notices
    ADD COLUMN site_explanation_at TIMESTAMPTZ,
    ADD COLUMN site_explanation_source_yn BOOLEAN,
    ADD COLUMN site_explanation_observed BOOLEAN NOT NULL DEFAULT FALSE;

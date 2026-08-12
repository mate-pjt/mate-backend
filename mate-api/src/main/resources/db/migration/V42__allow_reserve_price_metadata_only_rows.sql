ALTER TABLE bid_notice_result_reserve_price_staging_rows
    DROP CONSTRAINT chk_bn_result_reserve_staging_sequence,
    DROP CONSTRAINT chk_bn_result_reserve_staging_price,
    DROP CONSTRAINT chk_bn_result_reserve_staging_declared_count;

ALTER TABLE bid_notice_result_reserve_price_staging_rows
    ALTER COLUMN sequence_no DROP NOT NULL,
    ALTER COLUMN candidate_price DROP NOT NULL,
    ALTER COLUMN declared_reserve_price_count DROP NOT NULL;

ALTER TABLE bid_notice_result_reserve_price_staging_rows
    ADD CONSTRAINT chk_bn_result_reserve_staging_candidate_pair
        CHECK ((sequence_no IS NULL) = (candidate_price IS NULL)),
    ADD CONSTRAINT chk_bn_result_reserve_staging_sequence
        CHECK (sequence_no IS NULL OR sequence_no BETWEEN 1 AND 15),
    ADD CONSTRAINT chk_bn_result_reserve_staging_price
        CHECK (candidate_price IS NULL OR candidate_price >= 0),
    ADD CONSTRAINT chk_bn_result_reserve_staging_declared_count
        CHECK (
            declared_reserve_price_count IS NULL
            OR declared_reserve_price_count BETWEEN 0 AND 15
        );

ALTER TABLE bid_notice_results
    DROP CONSTRAINT chk_bn_result_reserve_count,
    ADD CONSTRAINT chk_bn_result_reserve_count
        CHECK (
            declared_reserve_price_count IS NULL
            OR declared_reserve_price_count BETWEEN 0 AND 15
        );

COMMENT ON COLUMN bid_notice_result_reserve_price_staging_rows.sequence_no IS
    '나라장터 복수예가순번. 후보가 없는 metadata-only 정상 응답은 NULL';
COMMENT ON COLUMN bid_notice_result_reserve_price_staging_rows.candidate_price IS
    '나라장터 기초예정가격. 후보가 없는 metadata-only 정상 응답은 NULL';
COMMENT ON COLUMN bid_notice_result_reserve_price_staging_rows.declared_reserve_price_count IS
    '나라장터 총예가건수 선택값. 미제공 시 NULL';

-- 정상 관측 완료 응답의 집계다. NULL은 legacy 또는 직접 실패·중립 종료 등 완료 집계 미기록을 뜻한다.
-- 실패 item 수는 공고 수와 단위가 달라 total_count를 넘을 수 있다.
ALTER TABLE nara_collection_run_operations
    ADD COLUMN restriction_has_rows_count INTEGER,
    ADD COLUMN restriction_no_rows_count INTEGER,
    ADD COLUMN restriction_failed_item_count INTEGER,
    ADD CONSTRAINT ck_restriction_completion_counts CHECK (
        (restriction_has_rows_count IS NULL AND restriction_no_rows_count IS NULL AND restriction_failed_item_count IS NULL)
        OR (restriction_has_rows_count IS NOT NULL AND restriction_no_rows_count IS NOT NULL AND restriction_failed_item_count IS NOT NULL
            AND operation IN ('LICENSE_LIMIT', 'PARTICIPATION_REGION')
            AND restriction_has_rows_count >= 0 AND restriction_no_rows_count >= 0 AND restriction_failed_item_count >= 0
            AND restriction_has_rows_count::BIGINT + restriction_no_rows_count::BIGINT <= total_count)
    );

-- 게시 시각과 별개로 실제 정상 응답의 시각·원문을 보존한다. 과거 행에는 기준을 추정하지 않는다.
ALTER TABLE bid_notice_license_limit_publications
    ADD COLUMN observed_at TIMESTAMPTZ,
    ADD COLUMN observation_source_payload_id BIGINT REFERENCES bid_notice_license_limit_source_payloads(id),
    ADD CONSTRAINT ck_license_publication_observation_pair CHECK
        ((observed_at IS NULL) = (observation_source_payload_id IS NULL));

ALTER TABLE bid_notice_participation_region_publications
    ADD COLUMN observed_at TIMESTAMPTZ,
    ADD COLUMN observation_source_payload_id BIGINT REFERENCES bid_notice_participation_region_source_payloads(id),
    ADD CONSTRAINT ck_region_publication_observation_pair CHECK
        ((observed_at IS NULL) = (observation_source_payload_id IS NULL));

-- 공용 진단 원문 ID는 enrichment_type에 따른 서로 다른 원문 테이블을 참조하므로 reader가 유형과 존재를 검증한다.
-- RUN_STARTED는 미응답 진단이며 원문 ID가 없다. 실패 진단은 정상 게시 기준을 바꾸지 않는다.
ALTER TABLE bid_notice_enrichment_statuses
    ADD COLUMN diagnostic_observed_at TIMESTAMPTZ,
    ADD COLUMN diagnostic_kind VARCHAR(20),
    ADD COLUMN diagnostic_source_payload_id BIGINT,
    ADD CONSTRAINT ck_restriction_diagnostic_observation CHECK (
        (diagnostic_observed_at IS NULL AND diagnostic_kind IS NULL AND diagnostic_source_payload_id IS NULL)
        OR (diagnostic_observed_at IS NOT NULL AND diagnostic_kind IS NOT NULL AND collection_run_id IS NOT NULL
            AND enrichment_type IN ('LICENSE_LIMIT', 'PARTICIPATION_REGION')
            AND ((diagnostic_kind = 'FETCHED' AND diagnostic_source_payload_id IS NOT NULL AND diagnostic_source_payload_id > 0)
                OR (diagnostic_kind = 'RUN_STARTED' AND diagnostic_source_payload_id IS NULL)))
    );

-- NULL은 선택 집합을 기록하기 전 게시다. 새 HAS_ROWS는 전체 선택 원문 수, NO_ROWS는 0을 저장한다.
ALTER TABLE bid_notice_license_limit_publications
    ADD COLUMN selected_source_count INTEGER,
    ADD CONSTRAINT ck_license_publication_selected_source_count CHECK (
        selected_source_count IS NULL
        OR (outcome = 'HAS_ROWS' AND selected_source_count > 0)
        OR (outcome = 'NO_ROWS' AND selected_source_count = 0)
    );

-- 페이지를 합쳐 게시한 정확한 원문 집합이다. 게시 교체와 같은 트랜잭션에서 전부 교체한다.
CREATE TABLE bid_notice_license_limit_publication_sources (
    bid_notice_id BIGINT NOT NULL REFERENCES bid_notice_license_limit_publications(bid_notice_id) ON DELETE CASCADE,
    source_payload_id BIGINT NOT NULL REFERENCES bid_notice_license_limit_source_payloads(id) ON DELETE RESTRICT,
    PRIMARY KEY (bid_notice_id, source_payload_id)
);

CREATE INDEX idx_license_publication_sources_payload
    ON bid_notice_license_limit_publication_sources(source_payload_id);

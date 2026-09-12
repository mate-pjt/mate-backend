-- 기존 공고별 지역 행은 계속 유지하고, 원문마다 정규화한 집합을 별도로 보존한다.
-- receipt는 정규화 기록이며 성공 인증이 아니다. 조회 시 공통 Job 상태를 함께 확인해야 한다.
CREATE TABLE bid_notice_participation_region_source_receipts (
    source_payload_id BIGINT PRIMARY KEY REFERENCES bid_notice_participation_region_source_payloads(id),
    item_count INTEGER NOT NULL CHECK (item_count >= 0),
    succeeded_item_count INTEGER NOT NULL CHECK (succeeded_item_count >= 0),
    failed_item_count INTEGER NOT NULL CHECK (failed_item_count >= 0),
    result_digest VARCHAR(64) NOT NULL CHECK (result_digest ~ '^[0-9a-f]{64}$'),
    normalized_at TIMESTAMPTZ NOT NULL,
    CONSTRAINT chk_bn_region_receipt_counts CHECK (succeeded_item_count + failed_item_count <= item_count)
);

COMMENT ON TABLE bid_notice_participation_region_source_receipts IS
    '원문별 최초 정규화 기록. 항목 0건도 기록하며 수집 성공 여부는 공통 Job이 소유한다.';
COMMENT ON COLUMN bid_notice_participation_region_source_receipts.normalized_at IS
    '최초 정규화 기록 시각. 원천 응답 수집 시각이나 성공 최신성 기준이 아니다.';
COMMENT ON COLUMN bid_notice_participation_region_source_receipts.result_digest IS
    '파싱 성공·실패 항목 전체의 정규화된 SHA-256. 재호출 시 실패 내용 변경도 거절하며 원문을 로그에 노출하지 않는다.';

CREATE TABLE bid_notice_participation_region_source_items (
    id BIGSERIAL PRIMARY KEY,
    source_payload_id BIGINT NOT NULL REFERENCES bid_notice_participation_region_source_receipts(source_payload_id),
    bid_notice_id BIGINT NOT NULL REFERENCES bid_notices(id),
    region_id BIGINT REFERENCES regions(id),
    raw_region_name VARCHAR(200) NOT NULL CHECK (btrim(raw_region_name) <> ''),
    normalized_region_name VARCHAR(200) CHECK (normalized_region_name IS NULL OR btrim(normalized_region_name) <> ''),
    mapping_status VARCHAR(40) NOT NULL CHECK (
        mapping_status IN ('MATCHED_EXACT', 'MATCHED_BY_NORMALIZATION', 'MATCHED_BY_ALIAS', 'NEEDS_REVIEW', 'UNMATCHED')
    ),
    limit_sequence_no INTEGER CHECK (limit_sequence_no IS NULL OR limit_sequence_no > 0)
);

CREATE UNIQUE INDEX uq_bn_region_source_item_identity
    ON bid_notice_participation_region_source_items(source_payload_id, bid_notice_id, COALESCE(limit_sequence_no, -1), raw_region_name);
CREATE INDEX idx_bn_region_source_item_notice
    ON bid_notice_participation_region_source_items(bid_notice_id, source_payload_id);

COMMENT ON TABLE bid_notice_participation_region_source_items IS
    '원문별 정규화 지역 집합. 다른 원문 처리로 이전 집합을 덮지 않으며 공개 current 집합과 독립적이다.';
-- 과거 원문은 이미 공고별 행을 공유하므로 불완전한 행을 완전한 집합으로 추정해 backfill하지 않는다.

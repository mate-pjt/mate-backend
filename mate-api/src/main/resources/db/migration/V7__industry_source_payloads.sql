-- 나라장터 업종 마스터 원문 응답을 보존하는 snapshot 테이블이다.
-- Airflow는 나라장터 응답 JSON을 그대로 전달하고, backend는 이 테이블에 원문을 남긴 뒤 같은 요청 안에서 업종 마스터로 정규화한다.
CREATE TABLE industry_source_payloads (
    id BIGSERIAL PRIMARY KEY,
    source VARCHAR(30) NOT NULL,
    operation VARCHAR(100) NOT NULL,
    request_key VARCHAR(200) NOT NULL,
    request_params JSONB NOT NULL,
    payload_json JSONB NOT NULL,
    fetched_at TIMESTAMPTZ NOT NULL,
    processed_at TIMESTAMPTZ,
    status VARCHAR(30) NOT NULL,
    item_count INTEGER NOT NULL DEFAULT 0,
    processed_item_count INTEGER NOT NULL DEFAULT 0,
    failed_item_count INTEGER NOT NULL DEFAULT 0,
    error_message VARCHAR(1000),
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT uq_industry_source_payload_request_key UNIQUE (request_key),
    CONSTRAINT chk_industry_source_payload_request_key_not_blank CHECK (btrim(request_key) <> ''),
    CONSTRAINT chk_industry_source_payload_status CHECK (status IN ('RECEIVED', 'PROCESSED', 'FAILED')),
    CONSTRAINT chk_industry_source_payload_item_count_non_negative CHECK (item_count >= 0),
    CONSTRAINT chk_industry_source_payload_processed_count_non_negative CHECK (processed_item_count >= 0),
    CONSTRAINT chk_industry_source_payload_failed_count_non_negative CHECK (failed_item_count >= 0)
);

CREATE INDEX idx_industry_source_payloads_operation
    ON industry_source_payloads(operation);

CREATE INDEX idx_industry_source_payloads_status
    ON industry_source_payloads(status);

CREATE INDEX idx_industry_source_payloads_fetched_at
    ON industry_source_payloads(fetched_at);

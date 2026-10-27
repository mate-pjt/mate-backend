-- 기존 상세 원문은 보존하되 출처나 적용 버전을 추정하지 않는다.
ALTER TABLE bid_notices
    ADD COLUMN contract_method_detail_source_version_at TIMESTAMPTZ,
    ADD COLUMN contract_method_detail_source_payload_id BIGINT REFERENCES bid_notice_source_payloads(id),
    ADD COLUMN contract_method_detail_method VARCHAR(30);

COMMENT ON COLUMN bid_notices.contract_method_detail_source_version_at IS '상세 원문을 해석한 공고 버전. NULL은 출처 미확인';
COMMENT ON COLUMN bid_notices.contract_method_detail_source_payload_id IS '상세 원문을 실제로 파싱한 source payload. 삭제 cascade 없음';
COMMENT ON COLUMN bid_notices.contract_method_detail_method IS '상세 원문 당시의 기본 계약방법. 현재 본문과 독립적인 스냅샷';
COMMENT ON COLUMN bid_notices.contract_method_grade IS '마지막 상세 관측의 등급. 현재성은 출처 버전과 기본 계약방법 일치로 판단';
COMMENT ON COLUMN bid_notices.contract_method_raw IS '마지막 상세 관측의 trim 전 원문. 출처 미확인 기존 값도 보존';

-- 구버전 쓰기가 현재 계약방법만 바꿀 수 있으므로 등급은 스냅샷의 방법에 묶는다.
ALTER TABLE bid_notices DROP CONSTRAINT chk_bid_notices_contract_method_grade;
ALTER TABLE bid_notices
    ADD CONSTRAINT chk_bid_notices_contract_method_grade
        CHECK (contract_method_grade IS NULL OR contract_method_grade BETWEEN 1 AND 7),
    ADD CONSTRAINT chk_bid_notices_contract_method_detail_snapshot
        CHECK (
            (contract_method_detail_source_version_at IS NULL
             AND contract_method_detail_source_payload_id IS NULL
             AND contract_method_detail_method IS NULL)
            OR
            (contract_method_detail_source_version_at IS NOT NULL
             AND contract_method_detail_source_payload_id IS NOT NULL
             AND contract_method_detail_method IS NOT NULL
             AND contract_method_raw IS NOT NULL
             AND contract_method_detail_method IN ('GENERAL', 'LIMITED', 'NOMINATION', 'PRIVATE')
             AND (contract_method_grade IS NULL OR contract_method_detail_method = 'LIMITED')
             AND source_version_at IS NOT NULL
             AND contract_method_detail_source_version_at <= source_version_at
             AND (contract_method_detail_source_version_at < source_version_at
                  OR contract_method_detail_method IS NOT DISTINCT FROM contract_method))
        );

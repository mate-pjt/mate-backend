-- 제약 교체 중에는 새로 쓰는 값만 검사하고, 기존 행 검사는 다음 트랜잭션에서 수행한다.
-- 기존 상세 출처와 제한경쟁 등급 검사를 유지하고 협상계약 원문도 허용한다.
ALTER TABLE bid_notices
    DROP CONSTRAINT chk_bid_notices_contract_method_detail_snapshot,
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
             AND contract_method_detail_method IN ('GENERAL', 'LIMITED', 'NOMINATION', 'PRIVATE', 'NEGOTIATED')
             AND (contract_method_grade IS NULL OR contract_method_detail_method = 'LIMITED')
             AND source_version_at IS NOT NULL
             AND contract_method_detail_source_version_at <= source_version_at
             AND (contract_method_detail_source_version_at < source_version_at
                  OR contract_method_detail_method IS NOT DISTINCT FROM contract_method))
        ) NOT VALID;

-- 기존 개인 필터를 바꾸지 않고 계약방법 다섯 가지를 함께 저장할 수 있도록 한다.
ALTER TABLE account_bid_notice_filters
    DROP CONSTRAINT chk_account_bid_notice_filters_contract_methods,
    ADD CONSTRAINT chk_account_bid_notice_filters_contract_methods CHECK (
        contract_methods <@ ARRAY['GENERAL', 'LIMITED', 'NOMINATION', 'PRIVATE', 'NEGOTIATED']::VARCHAR[]
        AND cardinality(contract_methods) <= 5
    ) NOT VALID;

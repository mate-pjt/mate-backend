-- 면허제한 source payload가 어떤 공고 호출 결과인지 직접 알 수 있게 공고번호/차수를 컬럼으로 보관한다.
-- request_params JSON은 원본 파라미터 보존용이고, 완료 여부 조회는 안정적인 컬럼을 기준으로 수행한다.
ALTER TABLE bid_notice_license_limit_source_payloads
    ADD COLUMN raw_bid_ntce_no VARCHAR(20),
    ADD COLUMN raw_bid_ntce_ord VARCHAR(10);

UPDATE bid_notice_license_limit_source_payloads
SET
    raw_bid_ntce_no = NULLIF(btrim(request_params ->> 'bidNtceNo'), ''),
    raw_bid_ntce_ord = NULLIF(btrim(request_params ->> 'bidNtceOrd'), '')
WHERE raw_bid_ntce_no IS NULL
  AND raw_bid_ntce_ord IS NULL;

ALTER TABLE bid_notice_license_limit_source_payloads
    ADD CONSTRAINT chk_bn_license_payload_bid_ntce_no_not_blank
        CHECK (raw_bid_ntce_no IS NULL OR btrim(raw_bid_ntce_no) <> ''),
    ADD CONSTRAINT chk_bn_license_payload_bid_ntce_ord_not_blank
        CHECK (raw_bid_ntce_ord IS NULL OR btrim(raw_bid_ntce_ord) <> '');

CREATE INDEX idx_bn_license_payloads_notice_key
    ON bid_notice_license_limit_source_payloads(raw_bid_ntce_no, raw_bid_ntce_ord)
    WHERE deleted_at IS NULL;

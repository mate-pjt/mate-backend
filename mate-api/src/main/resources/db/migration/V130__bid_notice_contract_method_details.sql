-- 기존 공고는 재해석하지 않고 상세값을 NULL로 남긴다.
ALTER TABLE bid_notices
    ADD COLUMN contract_method_grade SMALLINT,
    ADD COLUMN contract_method_raw TEXT;

COMMENT ON COLUMN bid_notices.contract_method_grade IS '제한경쟁의 명시적 1~7등급. 등급 없음 또는 기존 행은 NULL';
COMMENT ON COLUMN bid_notices.contract_method_raw IS '공백 제거 전 계약방법 원문. 기존 행은 NULL';

-- CHECK의 UNKNOWN 통과를 막아 계약방법 NULL에 등급을 연결할 수 없게 한다.
ALTER TABLE bid_notices
    ADD CONSTRAINT chk_bid_notices_contract_method_grade
        CHECK (contract_method_grade IS NULL OR
               (contract_method_grade BETWEEN 1 AND 7 AND
                contract_method IS NOT NULL AND contract_method = 'LIMITED'));

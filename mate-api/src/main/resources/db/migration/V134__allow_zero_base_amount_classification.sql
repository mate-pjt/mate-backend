-- 공고 전체 금액은 분류번호가 없고 물품·용역 금액은 정규화된 분류번호 0도 보존한다.
ALTER TABLE bid_notice_base_amounts DROP CONSTRAINT chk_bn_base_amount_identity;
ALTER TABLE bid_notice_base_amounts ADD CONSTRAINT chk_bn_base_amount_identity CHECK (
    (scope = 'NOTICE' AND bid_classification_no IS NULL)
    OR (scope = 'CLASSIFICATION' AND bid_classification_no IS NOT NULL
        AND bid_classification_no ~ '^(0|[1-9][0-9]*)$')
);

-- 파싱 실패도 원문과 분리된 안전한 결과 identity 후보를 nullable하게 보존한다.
-- identity를 확정할 수 없는 legacy·notice-wide·미귀속 실패는 기존처럼 두 column 모두 null일 수 있다.
ALTER TABLE bid_notice_result_source_failures
    ADD COLUMN bid_clsfc_no VARCHAR(50),
    ADD COLUMN rbid_no VARCHAR(50),
    -- 분류 후보는 원문 key 그대로 저장하므로 공백 보정 대신 비어 있거나 trim되지 않은 값을 거부한다.
    ADD CONSTRAINT chk_bn_result_failure_clsfc_identity CHECK (
        bid_clsfc_no IS NULL
        OR (bid_clsfc_no = btrim(bid_clsfc_no) AND bid_clsfc_no <> '')
    ),
    -- 회차 후보는 나라장터의 3자리 exact key만 허용하며 값을 추정하거나 기본값으로 채우지 않는다.
    ADD CONSTRAINT chk_bn_result_failure_rbid_identity CHECK (
        rbid_no IS NULL OR rbid_no ~ '^[0-9]{3}$'
    ),
    -- 분류 없이 회차만 귀속되는 불완전한 identity는 application attribution과 같은 의미로 차단한다.
    ADD CONSTRAINT chk_bn_result_failure_round_context CHECK (
        rbid_no IS NULL OR bid_clsfc_no IS NOT NULL
    );

-- OPEN failure를 공고·분류와 target/payload 귀속 근거로 한 번에 읽되 공고가 없는 failure에는 index row를 만들지 않는다.
CREATE INDEX idx_bn_result_failure_notice_clsfc_open
    ON bid_notice_result_source_failures (
        bid_notice_id,
        bid_clsfc_no,
        collection_target_id,
        source_payload_id
    )
    WHERE resolution_status = 'OPEN' AND bid_notice_id IS NOT NULL;

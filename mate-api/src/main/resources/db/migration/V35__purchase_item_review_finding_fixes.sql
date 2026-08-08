-- 미적용 target은 NULL로 표현하고 삭제 공고의 감사 연결을 보존한 채 종결할 수 있게 한다.
ALTER TABLE bid_notice_purchase_item_collection_targets
    DROP CONSTRAINT chk_bn_purchase_target_resolution,
    DROP CONSTRAINT chk_bn_purchase_target_apply,
    ALTER COLUMN apply_result DROP DEFAULT,
    ALTER COLUMN apply_result DROP NOT NULL;

UPDATE bid_notice_purchase_item_collection_targets
SET apply_result = NULL
WHERE apply_result = 'PENDING';

ALTER TABLE bid_notice_purchase_item_collection_targets
    ADD CONSTRAINT chk_bn_purchase_target_apply
        CHECK (apply_result IS NULL OR apply_result IN ('APPLIED', 'SUPERSEDED', 'FAILED_RETAINED', 'SKIPPED')),
    ADD CONSTRAINT chk_bn_purchase_target_resolution CHECK (
        (outcome = 'PENDING' AND resolved_at IS NULL AND external_failure_event_id IS NULL AND apply_result IS NULL)
        OR (
            outcome = 'SOURCE_RECEIVED'
            AND resolved_at IS NOT NULL
            AND external_failure_event_id IS NULL
            AND apply_result IS DISTINCT FROM 'SKIPPED'
        )
        OR (
            outcome = 'EXTERNAL_FAILED'
            AND resolved_at IS NOT NULL
            AND external_failure_event_id IS NOT NULL
            AND apply_result IS DISTINCT FROM 'SKIPPED'
        )
        OR (outcome = 'NOTICE_DELETED' AND resolved_at IS NOT NULL AND apply_result IS NOT DISTINCT FROM 'SKIPPED')
    );

CREATE INDEX idx_bn_purchase_failure_open_target
    ON bid_notice_purchase_item_source_failures(collection_target_id)
    WHERE resolution_status = 'OPEN';

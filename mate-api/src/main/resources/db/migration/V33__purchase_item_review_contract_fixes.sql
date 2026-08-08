-- MAT-61 review fixes: deleted snapshot targets and PURCHASE_ITEM Job operation pairing.
ALTER TABLE nara_source_payload_processing_jobs
    ADD CONSTRAINT chk_nara_source_payload_jobs_payload_operation_pair
        CHECK (
            (payload_type = 'PURCHASE_ITEM' AND collection_operation = 'PURCHASE_ITEM')
            OR (payload_type <> 'PURCHASE_ITEM' AND collection_operation IS DISTINCT FROM 'PURCHASE_ITEM')
        );

ALTER TABLE bid_notice_purchase_item_collection_targets
    DROP CONSTRAINT chk_bn_purchase_target_outcome,
    ADD CONSTRAINT chk_bn_purchase_target_outcome
        CHECK (outcome IN ('PENDING', 'SOURCE_RECEIVED', 'EXTERNAL_FAILED', 'NOTICE_DELETED')),
    DROP CONSTRAINT chk_bn_purchase_target_apply,
    ADD CONSTRAINT chk_bn_purchase_target_apply
        CHECK (apply_result IN ('PENDING', 'APPLIED', 'SUPERSEDED', 'FAILED_RETAINED', 'SKIPPED')),
    DROP CONSTRAINT chk_bn_purchase_target_resolution,
    ADD CONSTRAINT chk_bn_purchase_target_resolution CHECK (
        (outcome = 'PENDING' AND resolved_at IS NULL AND external_failure_event_id IS NULL AND apply_result <> 'SKIPPED')
        OR (outcome = 'SOURCE_RECEIVED' AND resolved_at IS NOT NULL AND external_failure_event_id IS NULL AND apply_result <> 'SKIPPED')
        OR (outcome = 'EXTERNAL_FAILED' AND resolved_at IS NOT NULL AND external_failure_event_id IS NOT NULL AND apply_result <> 'SKIPPED')
        OR (outcome = 'NOTICE_DELETED' AND resolved_at IS NOT NULL AND external_failure_event_id IS NULL AND apply_result = 'SKIPPED')
    );

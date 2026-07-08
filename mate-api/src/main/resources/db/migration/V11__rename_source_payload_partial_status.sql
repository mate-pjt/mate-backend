ALTER TABLE bid_notice_source_payloads
    DROP CONSTRAINT chk_bn_source_payload_status,
    DROP CONSTRAINT chk_bn_source_payload_processed_has_counts;

UPDATE bid_notice_source_payloads
SET status = 'PARTIALLY_PROCESSED'
WHERE status = 'PROCESSED_WITH_ERRORS';

ALTER TABLE bid_notice_source_payloads
    ADD CONSTRAINT chk_bn_source_payload_status
        CHECK (status IN ('RECEIVED', 'PROCESSING', 'RETRY_WAIT', 'PROCESSED', 'PARTIALLY_PROCESSED', 'FAILED')),
    ADD CONSTRAINT chk_bn_source_payload_processed_has_counts
        CHECK (
            status NOT IN ('PROCESSED', 'PARTIALLY_PROCESSED')
            OR (
                succeeded_item_count IS NOT NULL
                AND failed_item_count IS NOT NULL
                AND item_count = succeeded_item_count + failed_item_count
            )
        );

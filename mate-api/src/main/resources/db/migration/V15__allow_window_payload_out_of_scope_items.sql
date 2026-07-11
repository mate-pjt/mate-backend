-- WINDOW 응답은 현재 collection run 밖의 item도 포함할 수 있다.
-- item_count는 원문 전체 건수를 유지하고, 성공/실패 건수는 현재 run 처리 대상만 집계한다.
ALTER TABLE bid_notice_license_limit_source_payloads
    DROP CONSTRAINT chk_bn_license_payload_processed_has_counts,
    ADD CONSTRAINT chk_bn_license_payload_processed_has_counts
        CHECK (
            status NOT IN ('PROCESSED', 'PARTIALLY_PROCESSED')
            OR (
                request_scope = 'BID_NOTICE'
                AND item_count = succeeded_item_count + failed_item_count
            )
            OR (
                request_scope = 'WINDOW'
                AND succeeded_item_count + failed_item_count <= item_count
            )
        );

ALTER TABLE bid_notice_participation_region_source_payloads
    DROP CONSTRAINT chk_bn_participation_payload_processed_has_counts,
    ADD CONSTRAINT chk_bn_participation_payload_processed_has_counts
        CHECK (
            status NOT IN ('PROCESSED', 'PARTIALLY_PROCESSED')
            OR (
                request_scope = 'BID_NOTICE'
                AND item_count = succeeded_item_count + failed_item_count
            )
            OR (
                request_scope = 'WINDOW'
                AND succeeded_item_count + failed_item_count <= item_count
            )
        );

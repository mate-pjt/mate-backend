-- 공고 목록 원문의 실행 상태를 공통 처리 Job으로 완전히 이전한다.
-- 연결되지 않은 기존 원문은 자동 추정하지 않고 migration을 중단해 별도 이관하도록 한다.
DO $$
DECLARE
    unlinked_payload_count BIGINT;
BEGIN
    SELECT COUNT(*)
    INTO unlinked_payload_count
    FROM bid_notice_source_payloads
    WHERE processing_job_id IS NULL;

    IF unlinked_payload_count > 0 THEN
        RAISE EXCEPTION
            '공통 처리 Job과 연결되지 않은 공고 목록 원문이 있습니다. unlinkedPayloadCount=%',
            unlinked_payload_count
            USING ERRCODE = '23514';
    END IF;
END
$$;

DROP INDEX idx_bn_source_payloads_status;
DROP INDEX idx_bn_source_payloads_next_retry_at;
DROP INDEX idx_bn_source_payloads_processing_started_at;

ALTER TABLE bid_notice_source_payloads
    ALTER COLUMN processing_job_id SET NOT NULL,
    DROP CONSTRAINT chk_bn_source_payload_status,
    DROP CONSTRAINT chk_bn_source_payload_processing_attempt_count_non_negative,
    DROP CONSTRAINT chk_bn_source_payload_succeeded_item_count_non_negative,
    DROP CONSTRAINT chk_bn_source_payload_failed_item_count_non_negative,
    DROP CONSTRAINT chk_bn_source_payload_processing_has_token,
    DROP CONSTRAINT chk_bn_source_payload_retry_wait_has_next_retry_at,
    DROP CONSTRAINT chk_bn_source_payload_processed_has_counts,
    DROP COLUMN status,
    DROP COLUMN processed_at,
    DROP COLUMN error_message,
    DROP COLUMN processing_token,
    DROP COLUMN processing_started_at,
    DROP COLUMN processing_attempt_count,
    DROP COLUMN next_retry_at,
    DROP COLUMN succeeded_item_count,
    DROP COLUMN failed_item_count;

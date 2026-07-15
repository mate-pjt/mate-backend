-- 이 Contract migration은 운영 면허제한 원문 데이터가 없고,
-- 구버전 서버와 신버전 서버를 동시에 실행하는 rolling deployment가 아닌 현재 MVP 배포 전제를 따른다.
-- 운영 트래픽이 있는 환경에서는 애플리케이션 전환과 이 Contract를 서로 다른 배포로 분리해야 한다.

-- 공통 처리 Job과 연결되지 않은 원문은 자동 추정하거나 삭제하지 않고 migration을 중단한다.
DO $$
DECLARE
    unlinked_payload_count BIGINT;
BEGIN
    SELECT COUNT(*)
    INTO unlinked_payload_count
    FROM bid_notice_license_limit_source_payloads
    WHERE processing_job_id IS NULL;

    IF unlinked_payload_count > 0 THEN
        RAISE EXCEPTION
            '공통 처리 Job과 연결되지 않은 면허제한 원문이 있습니다. unlinkedPayloadCount=%',
            unlinked_payload_count
            USING ERRCODE = '23514';
    END IF;
END
$$;

DROP INDEX idx_bn_license_payloads_status;

ALTER TABLE bid_notice_license_limit_source_payloads
    ALTER COLUMN processing_job_id SET NOT NULL,
    DROP CONSTRAINT chk_bn_license_payload_status,
    DROP CONSTRAINT chk_bn_license_payload_succeeded_count_non_negative,
    DROP CONSTRAINT chk_bn_license_payload_failed_count_non_negative,
    DROP CONSTRAINT chk_bn_license_payload_processed_has_counts,
    DROP COLUMN status,
    DROP COLUMN processed_at,
    DROP COLUMN error_message,
    DROP COLUMN succeeded_item_count,
    DROP COLUMN failed_item_count;

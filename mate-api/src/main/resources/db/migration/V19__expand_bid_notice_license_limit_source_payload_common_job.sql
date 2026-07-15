-- 면허제한 원문이 공통 처리 Job을 사용할 수 있도록 DB 계약만 먼저 확장한다.
-- 애플리케이션 이관이 끝날 때까지 기존 실행 상태 컬럼과 연결되지 않은 원문을 그대로 허용한다.
ALTER TABLE nara_source_payload_processing_jobs
    DROP CONSTRAINT chk_nara_source_payload_jobs_payload_type,
    ADD CONSTRAINT chk_nara_source_payload_jobs_payload_type
        CHECK (payload_type IN ('PARTICIPATION_REGION', 'BID_NOTICE_LIST', 'LICENSE_LIMIT'));

ALTER TABLE bid_notice_license_limit_source_payloads
    ADD COLUMN processing_job_id BIGINT,
    ADD CONSTRAINT fk_bn_license_payload_processing_job
        FOREIGN KEY (processing_job_id)
        REFERENCES nara_source_payload_processing_jobs(id)
        ON DELETE RESTRICT,
    ADD CONSTRAINT uq_bn_license_payload_processing_job UNIQUE (processing_job_id);

-- 기초금액 Policy, Handler와 Finalizer가 같은 배포 단위에 준비된 뒤 공통 Job 종류를 활성화한다.
ALTER TABLE nara_source_payload_processing_jobs
    DROP CONSTRAINT chk_nara_source_payload_jobs_payload_type,
    ADD CONSTRAINT chk_nara_source_payload_jobs_payload_type
        CHECK (payload_type IN ('PARTICIPATION_REGION', 'BID_NOTICE_LIST', 'LICENSE_LIMIT', 'BASE_AMOUNT'));

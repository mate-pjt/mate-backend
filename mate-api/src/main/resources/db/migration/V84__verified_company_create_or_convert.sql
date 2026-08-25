-- 기존 완료 요청은 신규 등록으로 유지하고, 이후 요청은 신규 생성과 미인증 회사 인증을 구분해 재응답한다.
ALTER TABLE company_registration_requests
    ADD COLUMN registration_mode VARCHAR(16) NOT NULL DEFAULT 'CREATED',
    ADD CONSTRAINT chk_company_registration_requests_mode
        CHECK (registration_mode IN ('CREATED', 'CONVERTED'));

ALTER TABLE company_registration_requests
    ALTER COLUMN registration_mode DROP DEFAULT;

-- 미인증 회사 등록 당시 입력한 사업자번호는 과거 기록으로 남고, 회사는 증명서에서 확인한 번호로 바로잡힐 수 있다.
ALTER TABLE unverified_company_registration_requests
    DROP CONSTRAINT fk_unverified_company_registration_requests_company,
    ADD CONSTRAINT fk_unverified_company_registration_requests_company
        FOREIGN KEY (company_id) REFERENCES companies(id) ON DELETE RESTRICT;

-- 가입 연결별로 확인한 국세청 상태를 나라장터 회사 정보 수집 결과와 독립적으로 보존한다.
ALTER TABLE company_profile_enrichment_runs
    ADD COLUMN nts_business_status VARCHAR(20)
        CHECK (nts_business_status IS NULL OR
               (trigger_type = 'SIGNUP' AND nts_business_status IN ('ACTIVE', 'SUSPENDED', 'CLOSED')));

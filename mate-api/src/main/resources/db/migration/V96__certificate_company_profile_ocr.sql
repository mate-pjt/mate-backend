-- 기존 OCR 성공 row는 알 수 없는 증명서 회사 기본정보를 추정하지 않고 NULL로 보존한다.
-- 신규 성공 row는 회사명·전체 사업장 주소의 wire 원문, Backend 정규화값, 신뢰도와 증명서 출처를 한 묶음으로 저장한다.
ALTER TABLE business_registration_ocr_results
    ADD COLUMN company_name_raw VARCHAR(200),
    ADD COLUMN company_name_normalized VARCHAR(200),
    ADD COLUMN company_name_confidence NUMERIC(5, 4),
    ADD COLUMN company_name_provenance VARCHAR(50),
    ADD COLUMN business_address_raw VARCHAR(500),
    ADD COLUMN business_address_normalized VARCHAR(500),
    ADD COLUMN business_address_confidence NUMERIC(5, 4),
    ADD COLUMN business_address_provenance VARCHAR(50),
    ADD CONSTRAINT chk_business_registration_ocr_results_company_profile
        CHECK (
            (
                company_name_raw IS NULL
                AND company_name_normalized IS NULL
                AND company_name_confidence IS NULL
                AND company_name_provenance IS NULL
                AND business_address_raw IS NULL
                AND business_address_normalized IS NULL
                AND business_address_confidence IS NULL
                AND business_address_provenance IS NULL
            )
            OR
            (
                company_name_raw IS NOT NULL
                AND company_name_normalized IS NOT NULL
                AND company_name_confidence IS NOT NULL
                AND company_name_provenance IS NOT NULL
                AND business_address_raw IS NOT NULL
                AND business_address_normalized IS NOT NULL
                AND business_address_confidence IS NOT NULL
                AND business_address_provenance IS NOT NULL
                AND char_length(company_name_raw) BETWEEN 1 AND 200
                AND btrim(company_name_raw) <> ''
                AND char_length(company_name_normalized) BETWEEN 1 AND 200
                AND btrim(company_name_normalized) <> ''
                AND company_name_confidence BETWEEN 0 AND 1
                AND company_name_provenance = 'BUSINESS_REGISTRATION_CERTIFICATE_OCR'
                AND char_length(business_address_raw) BETWEEN 1 AND 500
                AND btrim(business_address_raw) <> ''
                AND char_length(business_address_normalized) BETWEEN 1 AND 500
                AND btrim(business_address_normalized) <> ''
                AND business_address_confidence BETWEEN 0 AND 1
                AND business_address_provenance = 'BUSINESS_REGISTRATION_CERTIFICATE_OCR'
            )
        );

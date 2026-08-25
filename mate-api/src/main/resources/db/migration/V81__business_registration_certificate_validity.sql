-- 기존 OCR 결과는 NULL로 유지하고 새 사업자등록증명 성공만 문서 종류와 발급일 사실을 함께 저장한다.
ALTER TABLE business_registration_ocr_results
    ADD COLUMN detected_document_kind VARCHAR(50),
    ADD COLUMN document_kind_confidence NUMERIC(5, 4),
    ADD COLUMN issue_date DATE,
    ADD COLUMN issue_date_confidence NUMERIC(5, 4),
    ADD CONSTRAINT chk_business_registration_ocr_results_certificate_facts
        CHECK (
            (
                detected_document_kind IS NULL
                AND document_kind_confidence IS NULL
                AND issue_date IS NULL
                AND issue_date_confidence IS NULL
            )
            OR
            (
                detected_document_kind = 'BUSINESS_REGISTRATION_CERTIFICATE'
                AND document_kind_confidence BETWEEN 0 AND 1
                AND issue_date IS NOT NULL
                AND issue_date_confidence BETWEEN 0 AND 1
            )
        );

-- 현재 OCR 시도를 끝내는 사용자 문서·발급일 실패 의미를 job allowlist에 추가한다.
ALTER TABLE company_document_ocr_jobs
    DROP CONSTRAINT chk_company_document_ocr_jobs_failure_category,
    ADD CONSTRAINT chk_company_document_ocr_jobs_failure_category
        CHECK (
            last_failure_category IS NULL
            OR last_failure_category IN (
                'UNREADABLE',
                'DOCUMENT_TYPE_UNDETERMINED',
                'DOCUMENT_TYPE_MISMATCH',
                'REQUIRED_FIELD_MISSING',
                'INVALID_FIELD_FORMAT',
                'ISSUE_DATE_UNAVAILABLE',
                'ISSUE_DATE_IN_FUTURE',
                'ISSUE_DATE_EXPIRED',
                'LOW_CONFIDENCE',
                'DAMAGED_FILE',
                'UNSUPPORTED_ACTUAL_TYPE',
                'CHECKSUM_MISMATCH',
                'BUSINESS_NUMBER_MISMATCH',
                'PROCESSING_TIMEOUT',
                'ENGINE_UNAVAILABLE',
                'INTERNAL_ERROR',
                'UPSTREAM_UNAVAILABLE',
                'INVALID_RESPONSE'
            )
        );

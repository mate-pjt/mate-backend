-- 인증 근거를 삭제해도 회사가 이미 입력한 개업일을 유지한다. V83의 나머지 조건과 기존 행은 그대로 둔다.
ALTER TABLE companies
    DROP CONSTRAINT chk_companies_verification_lifecycle,
    ADD CONSTRAINT chk_companies_verification_lifecycle
        CHECK (
            (
                verification_status = 'LEGACY'
                AND representative_name IS NOT NULL
                AND verified_at IS NULL
                AND verified_by_document_version_id IS NULL
                AND verification_evidence_purged_at IS NULL
            )
            OR
            (
                verification_status = 'UNVERIFIED'
                AND business_number ~ '^[0-9]{10}$'
                AND btrim(company_name) <> ''
                AND verified_at IS NULL
                AND verified_by_document_version_id IS NULL
                AND verification_evidence_purged_at IS NULL
            )
            OR
            (
                verification_status = 'VERIFIED'
                AND business_number ~ '^[0-9]{10}$'
                AND representative_name IS NOT NULL
                AND opening_date IS NOT NULL
                AND verified_at IS NOT NULL
                AND verified_at >= created_at
                AND (
                    (
                        verified_by_document_version_id IS NOT NULL
                        AND verification_evidence_purged_at IS NULL
                    )
                    OR
                    (
                        verified_by_document_version_id IS NULL
                        AND verification_evidence_purged_at IS NOT NULL
                        AND verification_evidence_purged_at >= verified_at
                    )
                )
            )
        ) NOT VALID;

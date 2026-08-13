-- 사업자등록증 series는 30일 복구 기간 동안 pointer와 version metadata를 보존한 채 논리 삭제한다.
ALTER TABLE company_documents
    DROP CONSTRAINT chk_company_documents_status,
    DROP CONSTRAINT chk_company_documents_lifecycle,
    ADD CONSTRAINT chk_company_documents_status
        CHECK (status IN ('ACTIVE', 'DELETED')),
    ADD CONSTRAINT chk_company_documents_lifecycle
        CHECK (
            (
                status = 'ACTIVE'
                AND deleted_at IS NULL
                AND purge_after IS NULL
                AND updated_at >= created_at
            )
            OR
            (
                status = 'DELETED'
                AND deleted_at IS NOT NULL
                AND purge_after IS NOT NULL
                AND deleted_at >= created_at
                AND updated_at = deleted_at
                AND purge_after = deleted_at + INTERVAL '30 days'
                AND purge_after >= created_at
            )
        );

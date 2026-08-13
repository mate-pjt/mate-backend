-- OCR가 quarantine object를 managed 영역으로 복사한 사실을 DB 결과와 독립적으로 보존한다.
-- PREPARED/COPIED 행은 DB commit 응답이 불명확해도 즉시 삭제하지 않고 별도 reconciliation worker가 회수한다.
ALTER TABLE company_document_ocr_jobs
    ADD CONSTRAINT uq_company_document_ocr_jobs_id_version UNIQUE (id, version_id);

CREATE TABLE company_document_managed_promotions (
    id UUID PRIMARY KEY,
    ocr_job_id UUID NOT NULL,
    version_id UUID NOT NULL,
    attempt_count INTEGER NOT NULL CHECK (attempt_count BETWEEN 1 AND 4),
    target_bucket VARCHAR(255) NOT NULL CHECK (btrim(target_bucket) <> ''),
    target_key VARCHAR(1024) NOT NULL CHECK (target_key LIKE 'managed/company-documents/%'),
    target_version_id VARCHAR(1024),
    purge_pass_count INTEGER NOT NULL DEFAULT 0 CHECK (purge_pass_count BETWEEN 0 AND 2),
    state VARCHAR(20) NOT NULL CHECK (state IN ('PREPARED', 'COPIED', 'RECONCILING', 'COMMITTED', 'CLEANED')),
    reconcile_after TIMESTAMPTZ NOT NULL,
    lease_owner UUID,
    lease_until TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL,
    CONSTRAINT fk_company_document_managed_promotions_job_version
        FOREIGN KEY (ocr_job_id, version_id)
        REFERENCES company_document_ocr_jobs(id, version_id)
        ON DELETE CASCADE,
    CONSTRAINT uq_company_document_managed_promotions_attempt UNIQUE (ocr_job_id, attempt_count),
    CONSTRAINT uq_company_document_managed_promotions_target UNIQUE (target_bucket, target_key),
    CONSTRAINT chk_company_document_managed_promotions_lifecycle CHECK (
        updated_at >= created_at
        AND reconcile_after >= created_at
        AND (target_version_id IS NULL OR btrim(target_version_id) <> '')
        AND ((lease_owner IS NULL) = (lease_until IS NULL))
        AND (
            (
                state = 'PREPARED'
                AND target_version_id IS NULL
                AND purge_pass_count BETWEEN 0 AND 1
                AND lease_owner IS NULL
            )
            OR (
                state = 'COPIED'
                AND target_version_id IS NOT NULL
                AND purge_pass_count = 0
                AND lease_owner IS NULL
            )
            OR (
                state = 'RECONCILING'
                AND lease_owner IS NOT NULL
                AND lease_until > updated_at
                AND (
                    (target_version_id IS NULL AND purge_pass_count BETWEEN 0 AND 1)
                    OR (target_version_id IS NOT NULL AND purge_pass_count = 0)
                )
            )
            OR (
                state = 'COMMITTED'
                AND target_version_id IS NOT NULL
                AND purge_pass_count = 0
                AND lease_owner IS NULL
            )
            OR (
                state = 'CLEANED'
                AND lease_owner IS NULL
                AND (
                    (target_version_id IS NULL AND purge_pass_count = 2)
                    OR target_version_id IS NOT NULL
                )
            )
        )
    )
);

CREATE INDEX idx_company_document_managed_promotions_reconcile
    ON company_document_managed_promotions(reconcile_after, created_at, id)
    WHERE state IN ('PREPARED', 'COPIED', 'RECONCILING');

-- 신규 managed object는 promotion UUID suffix로 cleanup 범위를 격리한다. 기존 suffix 없는 managed key도 이행 호환한다.
ALTER TABLE company_document_versions
    DROP CONSTRAINT chk_company_document_versions_storage,
    ADD CONSTRAINT chk_company_document_versions_storage
        CHECK (
            btrim(storage_bucket) <> ''
            AND (
                (
                    storage_key ~ '^quarantine/company-documents/[0-9]{4}/(0[1-9]|1[0-2])/[0-9a-f-]{36}/[0-9a-f-]{36}$'
                    AND storage_key LIKE ('%/' || document_id::text || '/' || id::text)
                )
                OR
                (
                    storage_key ~ '^managed/company-documents/[0-9]{4}/(0[1-9]|1[0-2])/[0-9a-f-]{36}/[0-9a-f-]{36}(/[0-9a-f-]{36})?$'
                    AND (
                        storage_key LIKE ('%/' || document_id::text || '/' || id::text)
                        OR storage_key LIKE ('%/' || document_id::text || '/' || id::text || '/%')
                    )
                )
            )
        );

-- 만료된 공식 검증 실패 교체 후보도 새 후보로 교체할 수 있고, 기존 managed exact version은 durable cleanup한다.
ALTER TABLE company_document_versions
    DROP CONSTRAINT chk_company_document_versions_managed_cleanup,
    ADD CONSTRAINT chk_company_document_versions_managed_cleanup
        CHECK (
            status IN ('VERIFICATION_FAILED', 'VERIFICATION_REJECTED')
            OR managed_cleanup_pending = FALSE
        );

-- 교체된 OCR 실패·만료 upload candidate의 version을 모르는 quarantine object도 durable하게 전부 회수한다.
ALTER TABLE company_document_versions
    ADD COLUMN quarantine_purge_pending BOOLEAN NOT NULL DEFAULT FALSE,
    ADD CONSTRAINT chk_company_document_versions_quarantine_purge
        CHECK (
            quarantine_purge_pending = FALSE
            OR (
                status IN ('UPLOAD_READY', 'OCR_FAILED', 'REUPLOAD_REQUIRED')
                AND storage_key LIKE 'quarantine/company-documents/%'
            )
        );

CREATE INDEX idx_company_document_versions_quarantine_purge
    ON company_document_versions(updated_at, id)
    WHERE quarantine_purge_pending = TRUE;

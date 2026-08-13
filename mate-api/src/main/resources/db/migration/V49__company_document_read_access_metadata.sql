ALTER TABLE company_document_versions
    DROP CONSTRAINT chk_company_document_versions_number,
    ADD COLUMN uploader_display_name_snapshot VARCHAR(100),
    ADD COLUMN valid_from DATE,
    ADD COLUMN valid_until DATE,
    ADD COLUMN activated_at TIMESTAMPTZ,
    ADD CONSTRAINT chk_company_document_versions_number
        CHECK (
            (version_number = 1 AND replaces_version_id IS NULL)
            OR (version_number >= 2 AND replaces_version_id IS NOT NULL)
        ),
    ADD CONSTRAINT chk_company_document_versions_validity
        CHECK (
            (valid_from IS NULL AND valid_until IS NULL)
            OR (valid_from IS NOT NULL AND valid_until IS NOT NULL AND valid_from <= valid_until)
        );

UPDATE company_document_versions version
SET uploader_display_name_snapshot = account.name
FROM accounts account
WHERE account.id = version.uploader_account_id;

UPDATE company_document_versions version
SET activated_at = version.created_at
FROM company_documents document
WHERE document.current_version_id = version.id;

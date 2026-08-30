-- 검증된 사업자등록증명 revision을 회사 기본정보 변경 제안의 근거로 보존한다.
-- 문서·version·OCR 결과를 복합 FK로 묶어 서로 다른 OCR revision을 조합할 수 없게 한다.
ALTER TABLE company_documents
    ADD CONSTRAINT uq_company_documents_id_company UNIQUE (id, company_id);

ALTER TABLE company_profile_change_proposals
    ADD COLUMN source_document_id UUID,
    ADD COLUMN source_document_version_id UUID,
    ADD COLUMN source_ocr_result_id UUID,
    ADD CONSTRAINT fk_profile_proposal_source_document_company
        FOREIGN KEY (source_document_id, company_id)
        REFERENCES company_documents(id, company_id) ON DELETE RESTRICT,
    ADD CONSTRAINT fk_profile_proposal_source_document_version
        FOREIGN KEY (source_document_version_id, source_document_id)
        REFERENCES company_document_versions(id, document_id) ON DELETE RESTRICT,
    ADD CONSTRAINT fk_profile_proposal_source_ocr_revision
        FOREIGN KEY (source_ocr_result_id, source_document_version_id)
        REFERENCES business_registration_ocr_results(id, version_id) ON DELETE RESTRICT,
    DROP CONSTRAINT chk_profile_proposal_source_shape,
    ADD CONSTRAINT chk_profile_proposal_source_shape CHECK (
        (
            source_type = 'G2B_REPORT'
            AND source_snapshot_id IS NOT NULL
            AND source_run_id IS NULL
            AND source_step_id IS NULL
            AND baseline_run_id IS NULL
            AND source_document_id IS NULL
            AND source_document_version_id IS NULL
            AND source_ocr_result_id IS NULL
        )
        OR
        (
            source_type = 'NARA_REGISTERED_INDUSTRIES'
            AND source_snapshot_id IS NULL
            AND baseline_snapshot_id IS NULL
            AND source_run_id IS NOT NULL
            AND source_step_id IS NOT NULL
            AND source_document_id IS NULL
            AND source_document_version_id IS NULL
            AND source_ocr_result_id IS NULL
        )
        OR
        (
            source_type = 'BUSINESS_REGISTRATION_CERTIFICATE'
            AND source_snapshot_id IS NULL
            AND baseline_snapshot_id IS NULL
            AND source_run_id IS NULL
            AND source_step_id IS NULL
            AND baseline_run_id IS NULL
            AND source_document_id IS NOT NULL
            AND source_document_version_id IS NOT NULL
            AND source_ocr_result_id IS NOT NULL
        )
    );

-- 같은 회사·문서 version의 검증 완료 replay는 proposal header를 한 번만 만들 수 있다.
CREATE UNIQUE INDEX uq_profile_proposal_company_certificate_version
    ON company_profile_change_proposals(company_id, source_document_version_id)
    WHERE source_type = 'BUSINESS_REGISTRATION_CERTIFICATE';

-- 기본정보 item은 독립 필드의 before/after 문자열과 더 최신 증명서 supersession 근거를 저장한다.
ALTER TABLE company_profile_change_proposal_items
    ADD COLUMN basic_field VARCHAR(30),
    ADD COLUMN before_text_value VARCHAR(500),
    ADD COLUMN after_text_value VARCHAR(500),
    ADD COLUMN superseded_by_document_version_id UUID,
    ADD CONSTRAINT fk_profile_item_superseding_document_version
        FOREIGN KEY (superseded_by_document_version_id)
        REFERENCES company_document_versions(id) ON DELETE RESTRICT,
    DROP CONSTRAINT chk_profile_item_field_type,
    DROP CONSTRAINT chk_profile_item_typed_shape,
    DROP CONSTRAINT chk_profile_item_lifecycle,
    ADD CONSTRAINT chk_profile_item_field_type
        CHECK (field_type IN ('CAPABILITY_AMOUNT', 'PUBLIC_CERTIFICATION', 'INDUSTRY', 'BASIC_INFORMATION')),
    ADD CONSTRAINT chk_profile_item_typed_shape CHECK (
        (
            basic_field IS NULL
            AND before_text_value IS NULL
            AND after_text_value IS NULL
            AND (
                (
                    field_type = 'CAPABILITY_AMOUNT'
                    AND display_industry_id IS NOT NULL
                    AND normalized_source_name IS NOT NULL
                    AND char_length(normalized_source_name) BETWEEN 1 AND 300
                    AND certification_type IS NULL
                    AND before_certification_status IS NULL
                    AND after_certification_status IS NULL
                    AND source_certification_observation_id IS NULL
                    AND industry_item_type IS NULL
                    AND industry_id IS NULL
                    AND before_industry_present IS NULL
                    AND after_industry_present IS NULL
                    AND before_representative_status IS NULL
                    AND after_representative_status IS NULL
                    AND before_representative_industry_id IS NULL
                    AND after_representative_industry_id IS NULL
                    AND source_industry_observation_id IS NULL
                    AND (
                        (action = 'ADD' AND before_amount_krw IS NULL AND after_amount_krw IS NOT NULL)
                        OR (action = 'UPDATE' AND before_amount_krw IS NOT NULL AND after_amount_krw IS NOT NULL)
                        OR (action = 'REMOVE' AND before_amount_krw IS NOT NULL AND after_amount_krw IS NULL)
                    )
                )
                OR
                (
                    field_type = 'PUBLIC_CERTIFICATION'
                    AND display_industry_id IS NULL
                    AND normalized_source_name IS NULL
                    AND certification_type IN ('WOMEN_OWNED', 'DISABLED_OWNED', 'SOCIAL_ENTERPRISE')
                    AND before_amount_krw IS NULL
                    AND after_amount_krw IS NULL
                    AND before_representative_license IS NULL
                    AND after_representative_license IS NULL
                    AND source_capability_observation_id IS NULL
                    AND industry_item_type IS NULL
                    AND industry_id IS NULL
                    AND before_industry_present IS NULL
                    AND after_industry_present IS NULL
                    AND before_representative_status IS NULL
                    AND after_representative_status IS NULL
                    AND before_representative_industry_id IS NULL
                    AND after_representative_industry_id IS NULL
                    AND source_industry_observation_id IS NULL
                    AND (
                        (action = 'ADD' AND before_certification_status IS NULL AND after_certification_status IS NOT NULL)
                        OR (action = 'UPDATE' AND before_certification_status IS NOT NULL AND after_certification_status IS NOT NULL)
                        OR (action = 'REMOVE' AND before_certification_status IS NOT NULL AND after_certification_status IS NULL)
                    )
                )
                OR
                (
                    field_type = 'INDUSTRY'
                    AND industry_item_type = 'MEMBERSHIP'
                    AND industry_id IS NOT NULL
                    AND display_industry_id IS NULL
                    AND normalized_source_name IS NULL
                    AND certification_type IS NULL
                    AND before_amount_krw IS NULL
                    AND after_amount_krw IS NULL
                    AND before_representative_license IS NULL
                    AND after_representative_license IS NULL
                    AND before_certification_status IS NULL
                    AND after_certification_status IS NULL
                    AND source_capability_observation_id IS NULL
                    AND source_certification_observation_id IS NULL
                    AND before_representative_status IS NULL
                    AND after_representative_status IS NULL
                    AND before_representative_industry_id IS NULL
                    AND after_representative_industry_id IS NULL
                    AND (
                        (
                            action = 'ADD'
                            AND before_industry_present = FALSE
                            AND after_industry_present = TRUE
                            AND source_industry_observation_id IS NOT NULL
                        )
                        OR
                        (
                            action = 'REMOVE'
                            AND before_industry_present = TRUE
                            AND after_industry_present = FALSE
                            AND source_industry_observation_id IS NULL
                        )
                    )
                )
                OR
                (
                    field_type = 'INDUSTRY'
                    AND industry_item_type = 'REPRESENTATIVE_STATE'
                    AND action = 'UPDATE'
                    AND industry_id IS NULL
                    AND display_industry_id IS NULL
                    AND normalized_source_name IS NULL
                    AND certification_type IS NULL
                    AND before_amount_krw IS NULL
                    AND after_amount_krw IS NULL
                    AND before_representative_license IS NULL
                    AND after_representative_license IS NULL
                    AND before_certification_status IS NULL
                    AND after_certification_status IS NULL
                    AND source_capability_observation_id IS NULL
                    AND source_certification_observation_id IS NULL
                    AND before_industry_present IS NULL
                    AND after_industry_present IS NULL
                    AND before_representative_status IN ('SELECTED', 'NONE', 'UNDETERMINED')
                    AND after_representative_status IN ('SELECTED', 'NONE')
                    AND ((before_representative_status = 'SELECTED') = (before_representative_industry_id IS NOT NULL))
                    AND ((after_representative_status = 'SELECTED') = (after_representative_industry_id IS NOT NULL))
                    AND ((after_representative_status = 'SELECTED') = (source_industry_observation_id IS NOT NULL))
                )
            )
        )
        OR
        (
            field_type = 'BASIC_INFORMATION'
            AND basic_field IN ('COMPANY_NAME', 'REPRESENTATIVE_NAME', 'OPENING_DATE', 'BASE_ADDRESS')
            AND action IN ('ADD', 'UPDATE')
            AND target_key ~ '^[0-9a-f]{64}$'
            AND display_industry_id IS NULL
            AND normalized_source_name IS NULL
            AND certification_type IS NULL
            AND before_amount_krw IS NULL
            AND after_amount_krw IS NULL
            AND before_representative_license IS NULL
            AND after_representative_license IS NULL
            AND before_certification_status IS NULL
            AND after_certification_status IS NULL
            AND source_capability_observation_id IS NULL
            AND source_certification_observation_id IS NULL
            AND industry_item_type IS NULL
            AND industry_id IS NULL
            AND before_industry_present IS NULL
            AND after_industry_present IS NULL
            AND before_representative_status IS NULL
            AND after_representative_status IS NULL
            AND before_representative_industry_id IS NULL
            AND after_representative_industry_id IS NULL
            AND source_industry_observation_id IS NULL
            AND expected_target_version = 0
            AND after_text_value IS NOT NULL
            AND char_length(after_text_value) BETWEEN 1 AND 500
            AND btrim(after_text_value) <> ''
            AND (
                (action = 'ADD' AND before_text_value IS NULL)
                OR (
                    action = 'UPDATE'
                    AND before_text_value IS NOT NULL
                    AND char_length(before_text_value) BETWEEN 1 AND 500
                    AND btrim(before_text_value) <> ''
                )
            )
            AND (
                basic_field <> 'OPENING_DATE'
                OR (
                    after_text_value ~ '^[0-9]{4}-[0-9]{2}-[0-9]{2}$'
                    AND (before_text_value IS NULL OR before_text_value ~ '^[0-9]{4}-[0-9]{2}-[0-9]{2}$')
                )
            )
        )
    ),
    ADD CONSTRAINT chk_profile_item_lifecycle CHECK (
        updated_at >= created_at
        AND (
            (
                status = 'PENDING'
                AND superseded_by_snapshot_id IS NULL
                AND superseded_by_run_id IS NULL
                AND superseded_by_document_version_id IS NULL
                AND decided_by_account_id IS NULL
                AND decided_at IS NULL
            )
            OR
            (
                status IN ('ACCEPTED', 'REJECTED')
                AND superseded_by_snapshot_id IS NULL
                AND superseded_by_run_id IS NULL
                AND superseded_by_document_version_id IS NULL
                AND decided_by_account_id IS NOT NULL
                AND decided_at IS NOT NULL
            )
            OR
            (
                status = 'SUPERSEDED'
                AND decided_by_account_id IS NULL
                AND decided_at IS NULL
                AND (
                    (
                        field_type IN ('CAPABILITY_AMOUNT', 'PUBLIC_CERTIFICATION')
                        AND superseded_by_snapshot_id IS NOT NULL
                        AND superseded_by_run_id IS NULL
                        AND superseded_by_document_version_id IS NULL
                    )
                    OR
                    (
                        field_type = 'INDUSTRY'
                        AND superseded_by_snapshot_id IS NULL
                        AND superseded_by_run_id IS NOT NULL
                        AND superseded_by_document_version_id IS NULL
                    )
                    OR
                    (
                        field_type = 'BASIC_INFORMATION'
                        AND superseded_by_snapshot_id IS NULL
                        AND superseded_by_run_id IS NULL
                        AND superseded_by_document_version_id IS NOT NULL
                    )
                )
            )
        )
    );

CREATE INDEX idx_profile_items_pending_basic_information_scope
    ON company_profile_change_proposal_items(company_id, id)
    WHERE status = 'PENDING' AND field_type = 'BASIC_INFORMATION';

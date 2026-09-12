-- 최초 수집은 미래 재확인 시각을 합성하지 않는다. 기존 재확인 snapshot은 그대로 보존한다.
ALTER TABLE bid_notice_base_amount_collection_run_targets
    ADD COLUMN selection_origin VARCHAR(20) NOT NULL DEFAULT 'RECHECK',
    ADD COLUMN selected_at TIMESTAMPTZ;
UPDATE bid_notice_base_amount_collection_run_targets SET selected_at = created_at;
ALTER TABLE bid_notice_base_amount_collection_run_targets
    ALTER COLUMN selected_at SET NOT NULL,
    ALTER COLUMN selected_at SET DEFAULT CURRENT_TIMESTAMP,
    ALTER COLUMN selected_next_check_at DROP NOT NULL,
    ADD CONSTRAINT chk_bn_base_initial_selection CHECK (
        (selection_origin = 'RECHECK' AND selected_next_check_at IS NOT NULL)
        OR (selection_origin = 'INITIAL' AND selected_next_check_at IS NULL)
    );

-- 이 구분은 SUMMARY 선택에만 적용한다. 기존 DETAIL discovery를 재확인으로 오표시하지 않는다.
ALTER TABLE bid_notice_result_collection_targets
    ADD COLUMN summary_selection_origin VARCHAR(20),
    ADD COLUMN summary_selected_at TIMESTAMPTZ;
UPDATE bid_notice_result_collection_targets
SET summary_selection_origin = 'RECHECK', summary_selected_at = created_at
WHERE target_stage = 'SUMMARY';
ALTER TABLE bid_notice_result_collection_targets
    DROP CONSTRAINT chk_bn_result_summary_recheck_context,
    ADD CONSTRAINT chk_bn_result_summary_selection_context CHECK (
        (target_stage = 'DETAIL' AND summary_selection_origin IS NULL AND summary_selected_at IS NULL)
        OR (
            target_stage = 'SUMMARY' AND summary_selected_at IS NOT NULL AND summary_selection_origin IS NOT NULL
            AND (
                (summary_selection_origin = 'RECHECK' AND recheck_phase IS NOT NULL AND selected_next_check_at IS NOT NULL)
                OR (summary_selection_origin = 'INITIAL' AND recheck_phase IS NULL AND selected_next_check_at IS NULL)
            )
        )
    );

-- 재확인 writer의 기존 INSERT는 명시된 phase/nextCheckAt 그대로 RECHECK로 분류한다.
CREATE FUNCTION fill_bn_result_summary_selection() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF NEW.target_stage = 'SUMMARY' AND NEW.summary_selection_origin IS NULL THEN
        NEW.summary_selection_origin := 'RECHECK';
        NEW.summary_selected_at := NEW.created_at;
    END IF;
    RETURN NEW;
END;
$$;
CREATE TRIGGER trg_bn_result_summary_selection
    BEFORE INSERT ON bid_notice_result_collection_targets
    FOR EACH ROW EXECUTE FUNCTION fill_bn_result_summary_selection();

-- 0건 선택도 미선택과 구분한다. A blocked는 정상 제외가 아니며 완료 readiness에서 별도 검사한다.
CREATE TABLE nara_range_initial_target_snapshots (
    collection_run_id BIGINT NOT NULL REFERENCES nara_collection_runs(id) ON DELETE RESTRICT,
    phase VARCHAR(30) NOT NULL,
    selected_at TIMESTAMPTZ NOT NULL,
    notice_count INTEGER NOT NULL,
    selected_target_count INTEGER NOT NULL,
    blocked_notice_count INTEGER NOT NULL,
    PRIMARY KEY (collection_run_id, phase),
    CONSTRAINT chk_nara_initial_target_phase CHECK (phase IN ('BASE_AMOUNT', 'A_VALUE', 'BID_RESULT_SUMMARY')),
    CONSTRAINT chk_nara_initial_target_counts CHECK (
        notice_count >= 0 AND selected_target_count >= 0 AND blocked_notice_count >= 0
        AND selected_target_count + blocked_notice_count <= notice_count
        AND (phase = 'A_VALUE' OR (selected_target_count = notice_count AND blocked_notice_count = 0))
    )
);

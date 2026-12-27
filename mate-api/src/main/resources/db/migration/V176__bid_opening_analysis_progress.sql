-- 개찰 계산이 어디까지 확인했는지 남긴다. 서버를 다시 켤 때마다 지난 개찰을 모두 다시 읽지 않게 한다.
CREATE TABLE bid_opening_analysis_progress (
    id SMALLINT PRIMARY KEY DEFAULT 1 CHECK (id = 1),
    changes_checked_at TIMESTAMPTZ NOT NULL,
    full_check_date DATE NOT NULL,
    full_checked_result_id BIGINT NOT NULL,
    is_full_check_done BOOLEAN NOT NULL,
    failed_result_ids BIGINT[] NOT NULL
);
COMMENT ON TABLE bid_opening_analysis_progress IS '개찰 계산이 확인한 곳. 한 줄만 있고, 계산 작업이 한 번 돌 때마다 바꾼다.';
COMMENT ON COLUMN bid_opening_analysis_progress.changes_checked_at IS '이때까지 바뀐 개찰 결과는 모두 확인했다.';
COMMENT ON COLUMN bid_opening_analysis_progress.full_check_date IS '모든 개찰을 나눠 확인하고 있거나 확인을 마친 날. 하루는 새벽 4시(한국 시각)에 바뀐다.';
COMMENT ON COLUMN bid_opening_analysis_progress.full_checked_result_id IS '그날 이 회차 번호까지 확인했다. 마지막 묶음은 is_full_check_done으로만 남긴다.';
COMMENT ON COLUMN bid_opening_analysis_progress.is_full_check_done IS '그날 모든 개찰을 확인했는지.';
COMMENT ON COLUMN bid_opening_analysis_progress.failed_result_ids IS '계산하거나 저장하지 못해 다음에 다시 할 회차.';

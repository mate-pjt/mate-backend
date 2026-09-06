-- 기존 시도 근거 시각 published_at은 보존한다. 과거 행의 초기값은 실제 commit 시각 복원이 아니다.
-- 배포 시각을 넣으면 과거 공고가 모두 신규가 되므로 보관된 이력으로 초기화한 뒤 새 writer 호환 기본값을 둔다.
ALTER TABLE bid_notice_user_publications ADD COLUMN first_available_at TIMESTAMPTZ;
UPDATE bid_notice_user_publications SET first_available_at = published_at;
ALTER TABLE bid_notice_user_publications
    ALTER COLUMN first_available_at SET NOT NULL,
    ALTER COLUMN first_available_at SET DEFAULT clock_timestamp();
COMMENT ON COLUMN bid_notice_user_publications.first_available_at IS
    '최초 공개 기록 작성 시각. 기존 행은 published_at 이력으로 초기화했으며 정확한 commit 시각을 뜻하지 않는다.';
CREATE INDEX idx_mbe_publication_window ON bid_notice_user_publications(first_available_at, bid_notice_id);

-- 저장행 부재는 OFF다. OFF 기본행을 계정 전체에 미리 생성하지 않는다.
CREATE TABLE account_matched_bid_email_settings (
    account_id BIGINT PRIMARY KEY REFERENCES accounts(id) ON DELETE RESTRICT,
    enabled BOOLEAN NOT NULL DEFAULT FALSE,
    created_at TIMESTAMPTZ NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL,
    CONSTRAINT chk_mbe_setting_id CHECK (account_id > 0),
    CONSTRAINT chk_mbe_setting_times CHECK (updated_at >= created_at)
);
CREATE INDEX idx_mbe_enabled_accounts ON account_matched_bid_email_settings(account_id) WHERE enabled;

-- 회차 날짜와 최초 공개 반개구간은 한 번 저장한다. 상한·cursor는 유한한 계정 준비 범위를 나타낸다.
CREATE TABLE matched_bid_email_campaigns (
    id BIGSERIAL PRIMARY KEY,
    delivery_date DATE NOT NULL UNIQUE,
    window_start TIMESTAMPTZ NOT NULL,
    window_end TIMESTAMPTZ NOT NULL,
    prepared_at TIMESTAMPTZ NOT NULL,
    account_id_upper_bound BIGINT NOT NULL,
    account_cursor BIGINT NOT NULL DEFAULT 0,
    preparation_completed BOOLEAN NOT NULL DEFAULT FALSE,
    CONSTRAINT chk_mbe_campaign_id CHECK (id > 0),
    CONSTRAINT chk_mbe_campaign_window CHECK (
        window_end = (delivery_date + TIME '08:30') AT TIME ZONE 'Asia/Seoul'
        AND window_start = ((delivery_date - 1) + TIME '08:30') AT TIME ZONE 'Asia/Seoul'
        AND prepared_at >= window_end
    ),
    CONSTRAINT chk_mbe_campaign_cursor CHECK (0 <= account_cursor AND account_cursor <= account_id_upper_bound)
);

-- FK를 공개 행에 연결해 후보 복사 중 공고 본문 행 잠금과 공개 writer의 잠금 순서가 뒤집히지 않게 한다.
CREATE TABLE matched_bid_email_campaign_notices (
    campaign_id BIGINT NOT NULL REFERENCES matched_bid_email_campaigns(id) ON DELETE RESTRICT,
    bid_notice_id BIGINT NOT NULL REFERENCES bid_notice_user_publications(bid_notice_id) ON DELETE RESTRICT,
    PRIMARY KEY (campaign_id, bid_notice_id),
    CONSTRAINT chk_mbe_campaign_notice_ids CHECK (campaign_id > 0 AND bid_notice_id > 0)
);

-- 작업은 추천 snapshot을 보존한다. DB unique는 같은 계정 작업 생성을 막으며 SMTP exactly-once 보장이 아니다.
CREATE TABLE account_matched_bid_email_jobs (
    id BIGSERIAL PRIMARY KEY,
    campaign_id BIGINT NOT NULL REFERENCES matched_bid_email_campaigns(id) ON DELETE RESTRICT,
    account_id BIGINT NOT NULL REFERENCES accounts(id) ON DELETE RESTRICT,
    status VARCHAR(24) NOT NULL DEFAULT 'PENDING',
    filter_snapshot JSONB,
    recommendation_queried_at TIMESTAMPTZ,
    claim_token UUID,
    claim_expires_at TIMESTAMPTZ,
    next_attempt_at TIMESTAMPTZ,
    attempt_count INTEGER NOT NULL DEFAULT 0,
    created_at TIMESTAMPTZ NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL,
    completed_at TIMESTAMPTZ,
    error_kind VARCHAR(60),
    CONSTRAINT uq_mbe_job_account UNIQUE (campaign_id, account_id),
    CONSTRAINT chk_mbe_job_ids CHECK (id > 0 AND campaign_id > 0 AND account_id > 0),
    CONSTRAINT chk_mbe_job_status CHECK (status IN (
        'PENDING', 'READY', 'CLAIMED', 'SENDING', 'RETRY_WAIT', 'SENT', 'FAILED', 'UNKNOWN', 'SKIPPED_EMPTY', 'INELIGIBLE', 'EXPIRED'
    )),
    -- CLAIMED의 lease만 재확보 근거다. SENDING 이후는 token을 보존해 같은 시도의 늦은 결과만 대조한다.
    CONSTRAINT chk_mbe_job_claim CHECK (
        (status = 'CLAIMED' AND claim_token IS NOT NULL AND claim_expires_at IS NOT NULL AND claim_expires_at > updated_at)
        OR (status IN ('SENDING', 'SENT', 'UNKNOWN') AND claim_token IS NOT NULL AND claim_expires_at IS NULL)
        OR (status NOT IN ('CLAIMED', 'SENDING', 'SENT', 'UNKNOWN') AND claim_token IS NULL AND claim_expires_at IS NULL)
    ),
    CONSTRAINT chk_mbe_job_attempt_count CHECK (
        attempt_count BETWEEN 0 AND 3
        AND (status NOT IN ('SENDING', 'SENT', 'UNKNOWN', 'RETRY_WAIT') OR attempt_count >= 1)
        AND (status NOT IN ('PENDING', 'READY') OR attempt_count = 0)
        AND (status <> 'RETRY_WAIT' OR attempt_count < 3)
        AND (status <> 'CLAIMED' OR attempt_count < 3)
    ),
    CONSTRAINT chk_mbe_job_due CHECK (
        (status = 'RETRY_WAIT' AND next_attempt_at IS NOT NULL)
        OR (status <> 'RETRY_WAIT' AND next_attempt_at IS NULL)
    ),
    -- UNKNOWN도 자동 처리는 닫되 token은 보존한다. 같은 시도의 접수 성공 확인으로 SENT 정리는 가능하다.
    CONSTRAINT chk_mbe_job_completion CHECK (
        (status IN ('SENT', 'FAILED', 'UNKNOWN', 'SKIPPED_EMPTY', 'INELIGIBLE', 'EXPIRED') AND completed_at IS NOT NULL)
        OR (status NOT IN ('SENT', 'FAILED', 'UNKNOWN', 'SKIPPED_EMPTY', 'INELIGIBLE', 'EXPIRED') AND completed_at IS NULL)
    ),
    CONSTRAINT chk_mbe_job_times CHECK (
        created_at <= updated_at AND (completed_at IS NULL OR (created_at <= completed_at AND completed_at <= updated_at))
        AND (recommendation_queried_at IS NULL OR (created_at <= recommendation_queried_at AND recommendation_queried_at <= updated_at))
    ),
    CONSTRAINT chk_mbe_job_snapshot CHECK (
        (filter_snapshot IS NULL AND recommendation_queried_at IS NULL
            AND status IN ('PENDING', 'INELIGIBLE', 'EXPIRED', 'FAILED'))
        OR (filter_snapshot IS NOT NULL AND recommendation_queried_at IS NOT NULL
            AND COALESCE(jsonb_typeof(filter_snapshot) = 'object' AND filter_snapshot->'schemaVersion' = '1'::jsonb, FALSE))
    )
);
CREATE INDEX idx_mbe_job_preparation ON account_matched_bid_email_jobs(campaign_id, account_id) WHERE status = 'PENDING';
CREATE INDEX idx_mbe_job_ready ON account_matched_bid_email_jobs(campaign_id, id) WHERE status = 'READY';
CREATE INDEX idx_mbe_job_retry ON account_matched_bid_email_jobs(campaign_id, next_attempt_at, id) WHERE status = 'RETRY_WAIT';
CREATE INDEX idx_mbe_job_claim_lease ON account_matched_bid_email_jobs(campaign_id, claim_expires_at, id) WHERE status = 'CLAIMED';
CREATE INDEX idx_mbe_job_sending ON account_matched_bid_email_jobs(campaign_id, updated_at, id) WHERE status = 'SENDING';

-- 공고 카드 하나에 추천 분류들을 보존한다. 재시도 중 원문·개인 필터 변경으로 표시 내용이 바뀌지 않는다.
CREATE TABLE account_matched_bid_email_items (
    job_id BIGINT NOT NULL REFERENCES account_matched_bid_email_jobs(id) ON DELETE RESTRICT,
    bid_notice_id BIGINT NOT NULL REFERENCES bid_notice_user_publications(bid_notice_id) ON DELETE RESTRICT,
    notice_snapshot JSONB NOT NULL,
    PRIMARY KEY (job_id, bid_notice_id),
    CONSTRAINT chk_mbe_item_ids CHECK (job_id > 0 AND bid_notice_id > 0),
    CONSTRAINT chk_mbe_item_snapshot CHECK (COALESCE(
        jsonb_typeof(notice_snapshot) = 'object' AND notice_snapshot->'schemaVersion' = '1'::jsonb
        AND jsonb_typeof(notice_snapshot->'classifications') = 'array', FALSE
    ))
);

-- SMTP 시작 전에 같은 transaction으로 저장한다. 수신처와 실제 발송 내용은 민감값이므로 로그에 남기지 않는다.
CREATE TABLE matched_bid_email_attempts (
    id BIGSERIAL PRIMARY KEY,
    job_id BIGINT NOT NULL REFERENCES account_matched_bid_email_jobs(id) ON DELETE RESTRICT,
    attempt_no INTEGER NOT NULL,
    token UUID NOT NULL UNIQUE,
    recipient_email VARCHAR(254) NOT NULL,
    payload_snapshot JSONB NOT NULL,
    status VARCHAR(30) NOT NULL DEFAULT 'SENDING',
    started_at TIMESTAMPTZ NOT NULL,
    finished_at TIMESTAMPTZ,
    error_kind VARCHAR(60),
    CONSTRAINT uq_mbe_attempt_number UNIQUE (job_id, attempt_no),
    CONSTRAINT chk_mbe_attempt_ids CHECK (id > 0 AND job_id > 0 AND attempt_no BETWEEN 1 AND 3),
    CONSTRAINT chk_mbe_attempt_status CHECK (status IN ('SENDING', 'ACCEPTED', 'TEMPORARY_NOT_ACCEPTED', 'PERMANENT_NOT_ACCEPTED', 'UNKNOWN')),
    CONSTRAINT chk_mbe_attempt_completion CHECK (
        (status = 'SENDING' AND finished_at IS NULL)
        OR (status <> 'SENDING' AND finished_at IS NOT NULL AND finished_at >= started_at)
    ),
    CONSTRAINT chk_mbe_attempt_recipient CHECK (btrim(recipient_email) <> '' AND recipient_email !~ E'[\r\n]'),
    CONSTRAINT chk_mbe_attempt_snapshot CHECK (COALESCE(
        jsonb_typeof(payload_snapshot) = 'object' AND payload_snapshot->'schemaVersion' = '1'::jsonb
        AND jsonb_typeof(payload_snapshot->'cards') = 'array' AND jsonb_array_length(payload_snapshot->'cards') > 0, FALSE
    ))
);

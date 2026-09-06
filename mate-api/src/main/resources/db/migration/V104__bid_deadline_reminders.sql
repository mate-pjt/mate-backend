-- 공통 마감 간격은 삭제 후에도 남겨 과거 전달이 당시 규칙을 계속 참조할 수 있게 한다.
CREATE TABLE bid_deadline_reminder_rules (
    id BIGSERIAL PRIMARY KEY,
    interval_value INTEGER NOT NULL,
    interval_unit VARCHAR(10) NOT NULL,
    offset_minutes INTEGER NOT NULL,
    effective_from TIMESTAMPTZ NOT NULL,
    revision BIGINT NOT NULL DEFAULT 1,
    created_at TIMESTAMPTZ NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL,
    deleted_at TIMESTAMPTZ,
    created_by_principal VARCHAR(255) NOT NULL,
    created_by_operator_id BIGINT,
    updated_by_principal VARCHAR(255) NOT NULL,
    updated_by_operator_id BIGINT,
    CONSTRAINT chk_bdr_rule_interval CHECK (
        interval_value > 0 AND offset_minutes > 0
        AND interval_unit IN ('DAY', 'HOUR', 'MINUTE')
        -- INTEGER 곱셈이 먼저 넘치지 않도록 넓은 정수로 환산한다.
        AND offset_minutes::BIGINT = interval_value::BIGINT *
            CASE interval_unit WHEN 'DAY' THEN 1440::BIGINT WHEN 'HOUR' THEN 60::BIGINT WHEN 'MINUTE' THEN 1::BIGINT END
    ),
    CONSTRAINT chk_bdr_rule_revision CHECK (revision > 0),
    CONSTRAINT chk_bdr_rule_times CHECK (
        created_at <= effective_from AND effective_from <= updated_at
        AND (deleted_at IS NULL OR (created_at <= deleted_at AND deleted_at = updated_at))
    ),
    CONSTRAINT chk_bdr_rule_actor CHECK (
        btrim(created_by_principal) <> '' AND btrim(updated_by_principal) <> ''
        AND (created_by_operator_id IS NULL OR created_by_operator_id > 0)
        AND (updated_by_operator_id IS NULL OR updated_by_operator_id > 0)
    )
);

-- 표시 단위가 달라도 활성 환산 간격은 한 건만 허용한다. 삭제한 간격의 재등록은 허용한다.
CREATE UNIQUE INDEX uq_bdr_rule_active_offset
    ON bid_deadline_reminder_rules(offset_minutes) WHERE deleted_at IS NULL;

-- 초기 규칙은 migration에서 한 번만 만든다. 모든 규칙을 삭제한 운영자의 선택을 재시작이 바꾸지 않는다.
INSERT INTO bid_deadline_reminder_rules (
    interval_value, interval_unit, offset_minutes, effective_from, revision,
    created_at, updated_at, created_by_principal, updated_by_principal
) VALUES (3, 'DAY', 4320, CURRENT_TIMESTAMP, 1, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, 'migration', 'migration');

-- 적용 시작을 확정하지 못한 공고는 알림 대상에서 제외한다.
-- 업무 저장 경로가 현재 마감의 적용 시작을 확정한다.
ALTER TABLE bid_notices ADD COLUMN deadline_reminder_eligible_from TIMESTAMPTZ;
UPDATE bid_notices
SET deadline_reminder_eligible_from = CURRENT_TIMESTAMP
WHERE bid_end_date IS NOT NULL;

CREATE INDEX idx_bdr_alert_active_recipients
    ON account_bid_notice_alerts(bid_notice_id, registered_at, account_id)
    WHERE disabled_at IS NULL;

-- 전달 행이 다른 계정·공고·종류의 알림 ID를 연결하지 못하도록 참조할 조합을 DB에서 고정한다.
ALTER TABLE account_notifications
    ADD CONSTRAINT uq_account_notifications_delivery_reference UNIQUE (id, account_id, resource_id, type),
    DROP CONSTRAINT chk_account_notifications_type,
    ADD CONSTRAINT chk_account_notifications_type CHECK (
        type IN (
            'COMPANY_MEMBERSHIP_REQUEST_RECEIVED',
            'COMPANY_MEMBERSHIP_REQUEST_APPROVED',
            'COMPANY_MEMBERSHIP_REQUEST_REJECTED',
            'COMPANY_MEMBERSHIP_INVITATION_RECEIVED',
            'COMPANY_MERGE_REQUEST_RECEIVED',
            'COMPANY_MERGE_REJECTED',
            'COMPANY_MERGE_APPEAL_RECEIVED',
            'COMPANY_MERGE_INQUIRY_RECEIVED',
            'COMPANY_MERGE_CLEANUP_STARTED',
            'BID_NOTICE_CORRECTED',
            'BID_NOTICE_REANNOUNCED',
            'BID_NOTICE_RESULT_COMPLETED',
            'BID_NOTICE_DEADLINE_REMINDER'
        )
    );

-- 성공한 전달만 기록한다. 간격 변경이나 마감 A→B→A에도 같은 사건을 다시 저장하지 않는다.
CREATE TABLE bid_deadline_reminder_deliveries (
    account_id BIGINT NOT NULL,
    bid_notice_id BIGINT NOT NULL,
    deadline_at TIMESTAMPTZ NOT NULL,
    offset_minutes INTEGER NOT NULL,
    rule_id BIGINT NOT NULL,
    rule_revision BIGINT NOT NULL,
    interval_value INTEGER NOT NULL,
    interval_unit VARCHAR(10) NOT NULL,
    scheduled_at TIMESTAMPTZ NOT NULL,
    delivered_at TIMESTAMPTZ NOT NULL,
    notification_id BIGINT NOT NULL,
    notification_type VARCHAR(60) NOT NULL DEFAULT 'BID_NOTICE_DEADLINE_REMINDER',
    CONSTRAINT pk_bdr_delivery PRIMARY KEY (account_id, bid_notice_id, deadline_at, offset_minutes),
    CONSTRAINT fk_bdr_delivery_account FOREIGN KEY (account_id) REFERENCES accounts(id) ON DELETE RESTRICT,
    CONSTRAINT fk_bdr_delivery_notice FOREIGN KEY (bid_notice_id) REFERENCES bid_notices(id) ON DELETE RESTRICT,
    CONSTRAINT fk_bdr_delivery_rule FOREIGN KEY (rule_id) REFERENCES bid_deadline_reminder_rules(id) ON DELETE RESTRICT,
    CONSTRAINT uq_bdr_delivery_notification UNIQUE (notification_id),
    CONSTRAINT fk_bdr_delivery_notification FOREIGN KEY (notification_id, account_id, bid_notice_id, notification_type)
        REFERENCES account_notifications(id, account_id, resource_id, type) ON DELETE RESTRICT,
    CONSTRAINT chk_bdr_delivery_type CHECK (notification_type = 'BID_NOTICE_DEADLINE_REMINDER'),
    -- 현재 규칙과는 독립적으로 전달 당시 표시·환산 값을 보존하고 검증한다.
    CONSTRAINT chk_bdr_delivery_interval CHECK (
        interval_value > 0 AND offset_minutes > 0 AND rule_revision > 0
        AND interval_unit IN ('DAY', 'HOUR', 'MINUTE')
        AND offset_minutes::BIGINT = interval_value::BIGINT *
            CASE interval_unit WHEN 'DAY' THEN 1440::BIGINT WHEN 'HOUR' THEN 60::BIGINT WHEN 'MINUTE' THEN 1::BIGINT END
    ),
    CONSTRAINT chk_bdr_delivery_times CHECK (
        scheduled_at = deadline_at - offset_minutes * INTERVAL '1 minute'
        AND scheduled_at <= delivered_at AND delivered_at < deadline_at
    )
);

-- 소속 신청·승인·거절·초대에서 생긴 알림 사실만 보존한다. 화면 문구는 읽을 때 조합한다.
CREATE TABLE account_notifications (
    id BIGSERIAL PRIMARY KEY,
    account_id BIGINT NOT NULL,
    type VARCHAR(60) NOT NULL,
    resource_id BIGINT NOT NULL,
    created_at TIMESTAMPTZ NOT NULL,
    read_at TIMESTAMPTZ,
    CONSTRAINT fk_account_notifications_account
        FOREIGN KEY (account_id) REFERENCES accounts(id) ON DELETE RESTRICT,
    CONSTRAINT uq_account_notifications_fact UNIQUE (account_id, type, resource_id),
    CONSTRAINT chk_account_notifications_type CHECK (
        type IN (
            'COMPANY_MEMBERSHIP_REQUEST_RECEIVED',
            'COMPANY_MEMBERSHIP_REQUEST_APPROVED',
            'COMPANY_MEMBERSHIP_REQUEST_REJECTED',
            'COMPANY_MEMBERSHIP_INVITATION_RECEIVED'
        )
    ),
    CONSTRAINT chk_account_notifications_resource CHECK (resource_id > 0),
    CONSTRAINT chk_account_notifications_read_time CHECK (read_at IS NULL OR read_at >= created_at)
);

CREATE INDEX idx_account_notifications_account_created
    ON account_notifications(account_id, created_at DESC, id DESC);

CREATE INDEX idx_account_notifications_account_unread
    ON account_notifications(account_id, created_at DESC, id DESC)
    WHERE read_at IS NULL;

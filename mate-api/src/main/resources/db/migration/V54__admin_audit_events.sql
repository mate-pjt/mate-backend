-- 관리자 수동 재수집 명령의 접수와 terminal 결과를 append-only event로 보존한다.
CREATE TABLE admin_audit_events (
    id BIGSERIAL PRIMARY KEY,
    action VARCHAR(50) NOT NULL,
    command_id UUID NOT NULL,
    target_type VARCHAR(50) NOT NULL,
    target_id BIGINT NOT NULL,
    actor_principal VARCHAR(100) NOT NULL,
    actor_operator_id BIGINT,
    result VARCHAR(20) NOT NULL,
    safe_summary VARCHAR(1000) NOT NULL,
    error_code VARCHAR(100),
    occurred_at TIMESTAMPTZ NOT NULL,
    created_at TIMESTAMPTZ NOT NULL,
    CONSTRAINT fk_admin_audit_event_bid_notice
        FOREIGN KEY (target_id) REFERENCES bid_notices(id) ON DELETE RESTRICT,
    CONSTRAINT fk_admin_audit_event_operator
        FOREIGN KEY (actor_operator_id) REFERENCES platform_operators(id) ON DELETE RESTRICT,
    CONSTRAINT chk_admin_audit_event_action
        CHECK (action IN ('RECOLLECT_PURCHASE_ITEMS', 'RECOLLECT_BASE_AMOUNT', 'RECOLLECT_A_VALUE')),
    CONSTRAINT chk_admin_audit_event_target_type
        CHECK (target_type = 'BID_NOTICE'),
    CONSTRAINT chk_admin_audit_event_result
        CHECK (result IN ('ACCEPTED', 'COMPLETED', 'FAILED')),
    CONSTRAINT chk_admin_audit_event_actor_principal
        CHECK (btrim(actor_principal) <> ''),
    CONSTRAINT chk_admin_audit_event_safe_summary
        CHECK (btrim(safe_summary) <> ''),
    CONSTRAINT chk_admin_audit_event_error
        CHECK (
            (result = 'FAILED' AND error_code IS NOT NULL AND btrim(error_code) <> '')
            OR (result IN ('ACCEPTED', 'COMPLETED') AND error_code IS NULL)
        )
);

COMMENT ON TABLE admin_audit_events IS
    '관리자 명령의 append-only 감사 event. application은 INSERT와 조회만 수행한다.';
COMMENT ON COLUMN admin_audit_events.safe_summary IS
    'application 고정 policy가 생성한 안전한 요약. 원문 오류나 요청 payload를 저장하지 않는다.';

CREATE UNIQUE INDEX uq_admin_audit_event_accepted
    ON admin_audit_events(action, command_id)
    WHERE result = 'ACCEPTED';

CREATE UNIQUE INDEX uq_admin_audit_event_terminal
    ON admin_audit_events(action, command_id)
    WHERE result IN ('COMPLETED', 'FAILED');

CREATE INDEX idx_admin_audit_event_bid_notice_page
    ON admin_audit_events(target_type, target_id, occurred_at DESC, id DESC);

-- 기존 구매품목 수동 요청의 최초 actor와 실제 생성 시각을 보존한다.
INSERT INTO admin_audit_events (
    action, command_id, target_type, target_id, actor_principal, actor_operator_id,
    result, safe_summary, error_code, occurred_at, created_at
)
SELECT
    'RECOLLECT_PURCHASE_ITEMS', manual_execution_id, 'BID_NOTICE', bid_notice_id,
    requested_by_principal, requested_by_operator_id, 'ACCEPTED',
    '구매품목 수동 재수집 요청이 접수되었습니다.', NULL, created_at, created_at
FROM bid_notice_purchase_item_manual_collection_requests;

INSERT INTO admin_audit_events (
    action, command_id, target_type, target_id, actor_principal, actor_operator_id,
    result, safe_summary, error_code, occurred_at, created_at
)
SELECT
    'RECOLLECT_PURCHASE_ITEMS', manual_execution_id, 'BID_NOTICE', bid_notice_id,
    requested_by_principal, requested_by_operator_id,
    CASE WHEN status = 'FAILED' THEN 'FAILED' ELSE 'COMPLETED' END,
    CASE
        WHEN status = 'FAILED' THEN '구매품목 수동 재수집이 실패했습니다.'
        ELSE '구매품목 수동 재수집이 완료되었습니다.'
    END,
    CASE WHEN status = 'FAILED' THEN 'PURCHASE_ITEMS_BACKFILL_FAILED' ELSE NULL END,
    completed_at, completed_at
FROM bid_notice_purchase_item_manual_collection_requests
WHERE status IN ('SUCCEEDED', 'NO_DATA', 'FAILED');

-- 기존 기초금액/A값 수동 요청은 target_type으로 action을 결정한다.
INSERT INTO admin_audit_events (
    action, command_id, target_type, target_id, actor_principal, actor_operator_id,
    result, safe_summary, error_code, occurred_at, created_at
)
SELECT
    CASE
        WHEN target_type = 'BASE_AMOUNT' THEN 'RECOLLECT_BASE_AMOUNT'
        ELSE 'RECOLLECT_A_VALUE'
    END,
    manual_execution_id, 'BID_NOTICE', bid_notice_id,
    requested_by_principal, requested_by_operator_id, 'ACCEPTED',
    CASE
        WHEN target_type = 'BASE_AMOUNT' THEN '기초금액 수동 재수집 요청이 접수되었습니다.'
        ELSE 'A값 수동 재수집 요청이 접수되었습니다.'
    END,
    NULL, created_at, created_at
FROM bid_notice_base_amount_manual_collection_requests;

INSERT INTO admin_audit_events (
    action, command_id, target_type, target_id, actor_principal, actor_operator_id,
    result, safe_summary, error_code, occurred_at, created_at
)
SELECT
    CASE
        WHEN target_type = 'BASE_AMOUNT' THEN 'RECOLLECT_BASE_AMOUNT'
        ELSE 'RECOLLECT_A_VALUE'
    END,
    manual_execution_id, 'BID_NOTICE', bid_notice_id,
    requested_by_principal, requested_by_operator_id,
    CASE WHEN status = 'FAILED' THEN 'FAILED' ELSE 'COMPLETED' END,
    CASE
        WHEN target_type = 'BASE_AMOUNT' AND status = 'FAILED' THEN '기초금액 수동 재수집이 실패했습니다.'
        WHEN target_type = 'BASE_AMOUNT' THEN '기초금액 수동 재수집이 완료되었습니다.'
        WHEN status = 'FAILED' THEN 'A값 수동 재수집이 실패했습니다.'
        ELSE 'A값 수동 재수집이 완료되었습니다.'
    END,
    CASE
        WHEN target_type = 'BASE_AMOUNT' AND status = 'FAILED' THEN 'BASE_AMOUNT_BACKFILL_FAILED'
        WHEN target_type = 'A_VALUE' AND status = 'FAILED' THEN 'A_VALUE_BACKFILL_FAILED'
        ELSE NULL
    END,
    completed_at, completed_at
FROM bid_notice_base_amount_manual_collection_requests
WHERE status IN ('SUCCEEDED', 'NO_DATA', 'FAILED');

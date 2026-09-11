-- 정규화된 이름/문구가 도메인의 공백·코드포인트 길이와 일치하는지 검사한다.
-- 입력 value와 최대 글자 수를 받아 저장 가능한 값이면 true다. NULL은 false로 돌려 CHECK의 unknown 통과를 막는다.
-- PostgreSQL UTF-8 자체가 NUL과 짝 없는 surrogate 저장을 거부한다.
CREATE FUNCTION admin_notification_text_valid(value TEXT, maximum_length INTEGER)
RETURNS BOOLEAN LANGUAGE SQL IMMUTABLE PARALLEL SAFE AS $$
    SELECT COALESCE(
        char_length(value) BETWEEN 1 AND maximum_length
        AND value = btrim(value, U&'\0009\000A\000B\000C\000D\001C\001D\001E\001F\0020\00A0\1680\2000\2001\2002\2003\2004\2005\2006\2007\2008\2009\200A\2028\2029\202F\205F\3000')
        AND position(E'\r\n' IN value) = 0,
        FALSE
    )
$$;

-- 제목/본문/선택 경로를 받아 정규화된 평문 저장 계약을 만족하면 true다.
-- SQL은 저장 형태만 검사한다. 원문 정규화와 업무 입력 오류는 도메인이 소유한다.
CREATE FUNCTION admin_notification_content_valid(title TEXT, body TEXT, action_path TEXT)
RETURNS BOOLEAN LANGUAGE SQL IMMUTABLE PARALLEL SAFE AS $$
    SELECT admin_notification_text_valid(title, 300)
        AND admin_notification_text_valid(body, 5000)
        AND title !~ U&'[\0001-\001F\007F-\009F\2028\2029]'
        AND body !~ U&'[\0001-\0008\000B-\001F\007F-\009F]'
        AND (
            action_path IS NULL
            OR (
                admin_notification_text_valid(action_path, 1000)
                AND left(action_path, 1) = '/'
                AND left(action_path, 2) <> '//'
                AND position(chr(92) IN action_path) = 0
                AND position('://' IN action_path) = 0
                AND action_path !~* '%(25)*(2f|5c)'
                AND action_path !~ U&'[\0001-\0020\007F-\009F\00A0\1680\2000-\200A\2028\2029\202F\205F\3000]'
            )
        )
$$;

-- 이번 발송의 문구만 고칠 때는 원본 템플릿 행을 갱신하지 않는다.
-- 템플릿은 비활성화 뒤에도 과거 출처를 보존하며 물리 삭제를 참조 FK가 막는다.
CREATE TABLE admin_notification_templates (
    id BIGSERIAL PRIMARY KEY CHECK (id > 0),
    name TEXT NOT NULL,
    title TEXT NOT NULL,
    body TEXT NOT NULL,
    action_path TEXT,
    revision BIGINT NOT NULL DEFAULT 1 CHECK (revision > 0),
    disabled_at TIMESTAMPTZ,
    created_principal TEXT NOT NULL,
    -- 실제 운영자가 확인된 경우만 기존 운영자 이력과 연결한다. internal-api는 NULL이다.
    created_operator_id BIGINT REFERENCES platform_operators(id) ON DELETE RESTRICT,
    updated_principal TEXT NOT NULL,
    updated_operator_id BIGINT REFERENCES platform_operators(id) ON DELETE RESTRICT,
    created_at TIMESTAMPTZ NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL,
    CONSTRAINT chk_adn_template_name CHECK (admin_notification_text_valid(name, 100)),
    CONSTRAINT chk_adn_template_content CHECK (admin_notification_content_valid(title, body, action_path)),
    CONSTRAINT chk_adn_template_actor CHECK (
        btrim(created_principal) <> '' AND btrim(updated_principal) <> ''
        AND (created_operator_id IS NULL OR created_operator_id > 0)
        AND (updated_operator_id IS NULL OR updated_operator_id > 0)
    ),
    CONSTRAINT chk_adn_template_time CHECK (
        updated_at >= created_at
        AND (disabled_at IS NULL OR (disabled_at >= created_at AND disabled_at <= updated_at))
    )
);
CREATE INDEX idx_adn_template_page ON admin_notification_templates(created_at DESC, id DESC);

-- 발송 내용·대상 선택·출처는 확정 후 바꾸지 않는다. 총원 0은 요청 키 확보 거래의 준비 상태만 표현한다.
CREATE TABLE admin_notification_dispatches (
    id BIGSERIAL PRIMARY KEY CHECK (id > 0),
    request_key UUID NOT NULL UNIQUE,
    request_hash TEXT NOT NULL CHECK (request_hash ~ '^[0-9a-f]{64}$'),
    target_type TEXT NOT NULL,
    -- 키 소유자가 대상 자격을 확인할 때까지 존재 검사를 늦춘다. 참조 대상 삭제의 RESTRICT는 즉시 적용된다.
    company_id BIGINT REFERENCES companies(id) ON DELETE RESTRICT DEFERRABLE INITIALLY DEFERRED,
    account_id BIGINT REFERENCES accounts(id) ON DELETE RESTRICT DEFERRABLE INITIALLY DEFERRED,
    target_summary TEXT NOT NULL,
    title TEXT NOT NULL,
    body TEXT NOT NULL,
    action_path TEXT,
    source_template_id BIGINT REFERENCES admin_notification_templates(id) ON DELETE RESTRICT,
    source_template_name TEXT,
    source_template_revision BIGINT,
    created_principal TEXT NOT NULL CHECK (btrim(created_principal) <> ''),
    created_operator_id BIGINT REFERENCES platform_operators(id) ON DELETE RESTRICT
        CHECK (created_operator_id IS NULL OR created_operator_id > 0),
    confirmed_at TIMESTAMPTZ NOT NULL,
    completed_at TIMESTAMPTZ,
    recipient_count BIGINT NOT NULL DEFAULT 0,
    delivered_count BIGINT NOT NULL DEFAULT 0,
    failed_count BIGINT NOT NULL DEFAULT 0,
    status TEXT NOT NULL DEFAULT 'ACCEPTED',
    revision BIGINT NOT NULL DEFAULT 1 CHECK (revision > 0),
    recovery_round BIGINT NOT NULL DEFAULT 0 CHECK (recovery_round >= 0),
    next_process_at TIMESTAMPTZ,
    CONSTRAINT chk_adn_dispatch_target CHECK (
        (target_type = 'ALL_ACTIVE_ACCOUNTS' AND company_id IS NULL AND account_id IS NULL)
        OR (target_type = 'COMPANY_ACTIVE_MEMBERS' AND company_id IS NOT NULL AND company_id > 0 AND account_id IS NULL)
        OR (target_type = 'ACCOUNT' AND account_id IS NOT NULL AND account_id > 0 AND company_id IS NULL)
    ),
    -- 출처 없는 직접 작성과 ID/이름/revision 모두 있는 참조만 허용한다.
    CONSTRAINT chk_adn_dispatch_source CHECK (
        (source_template_id IS NULL AND source_template_name IS NULL AND source_template_revision IS NULL)
        OR (source_template_id IS NOT NULL AND source_template_id > 0
            AND source_template_name IS NOT NULL AND admin_notification_text_valid(source_template_name, 100)
            AND source_template_revision IS NOT NULL AND source_template_revision > 0)
    ),
    CONSTRAINT chk_adn_dispatch_content CHECK (admin_notification_content_valid(title, body, action_path)),
    -- 합산 overflow 없이 총원 = 전달 + 실패 + 미완료를 보장한다.
    CONSTRAINT chk_adn_dispatch_counts CHECK (
        recipient_count >= 0 AND delivered_count >= 0 AND failed_count >= 0
        AND delivered_count <= recipient_count AND failed_count <= recipient_count - delivered_count
    ),
    CONSTRAINT chk_adn_dispatch_status CHECK (
        (status = 'ACCEPTED' AND delivered_count = 0 AND failed_count = 0)
        OR (status = 'PROCESSING' AND recipient_count - delivered_count - failed_count > 0)
        OR (status = 'COMPLETED' AND recipient_count > 0 AND delivered_count = recipient_count AND failed_count = 0)
        OR (status = 'PARTIALLY_FAILED' AND delivered_count > 0 AND failed_count > 0
            AND recipient_count - delivered_count - failed_count = 0)
        OR (status = 'FAILED' AND recipient_count > 0 AND failed_count = recipient_count AND delivered_count = 0)
    ),
    CONSTRAINT chk_adn_dispatch_time CHECK (
        (status IN ('ACCEPTED', 'PROCESSING') AND completed_at IS NULL AND next_process_at IS NOT NULL)
        OR (status IN ('COMPLETED', 'PARTIALLY_FAILED', 'FAILED')
            AND completed_at IS NOT NULL AND completed_at >= confirmed_at AND next_process_at IS NULL)
    )
);
CREATE INDEX idx_adn_dispatch_due ON admin_notification_dispatches(next_process_at, id)
    WHERE status IN ('ACCEPTED', 'PROCESSING');
CREATE INDEX idx_adn_dispatch_history ON admin_notification_dispatches(confirmed_at DESC, id DESC);

-- INSERT 당시 임시 값이 아닌 같은 ID의 최종 행을 commit 전에 검사한다.
-- 요청 행 생성 뒤 단일 INSERT SELECT의 실제 저장 건수를 반영하기 위한 지연 제약이다.
-- 트리거가 받은 발송 ID의 최종 총원이 0이면 check_violation으로 거래 전체를 취소한다.
CREATE FUNCTION admin_notification_require_recipients()
RETURNS TRIGGER LANGUAGE plpgsql AS $$
BEGIN
    IF EXISTS (SELECT 1 FROM admin_notification_dispatches WHERE id = NEW.id AND recipient_count <= 0) THEN
        RAISE EXCEPTION 'admin notification requires recipients' USING ERRCODE = '23514';
    END IF;
    RETURN NULL;
END
$$;
CREATE CONSTRAINT TRIGGER chk_adn_dispatch_nonempty
    AFTER INSERT OR UPDATE ON admin_notification_dispatches
    DEFERRABLE INITIALLY DEFERRED
    FOR EACH ROW EXECUTE FUNCTION admin_notification_require_recipients();

-- 계정 ID가 확정 명단의 주인이다. 현재 소속이나 계정 활성 상태를 다시 연결해 명단을 바꾸지 않는다.
CREATE TABLE admin_notification_recipients (
    dispatch_id BIGINT NOT NULL REFERENCES admin_notification_dispatches(id) ON DELETE RESTRICT,
    account_id BIGINT NOT NULL REFERENCES accounts(id) ON DELETE RESTRICT,
    status TEXT NOT NULL DEFAULT 'PENDING',
    attempt_count INTEGER NOT NULL DEFAULT 0,
    total_attempt_count BIGINT NOT NULL DEFAULT 0,
    claim_token UUID,
    lease_expires_at TIMESTAMPTZ,
    next_attempt_at TIMESTAMPTZ,
    failure_code TEXT,
    notification_id BIGINT REFERENCES account_notifications(id) ON DELETE RESTRICT,
    delivered_at TIMESTAMPTZ,
    updated_at TIMESTAMPTZ NOT NULL,
    PRIMARY KEY (dispatch_id, account_id),
    CONSTRAINT chk_adn_recipient_ids CHECK (dispatch_id > 0 AND account_id > 0),
    CONSTRAINT chk_adn_recipient_status CHECK (status IN ('PENDING', 'PROCESSING', 'RETRY_WAIT', 'DELIVERED', 'FAILED')),
    CONSTRAINT chk_adn_recipient_attempts CHECK (
        attempt_count BETWEEN 0 AND 5 AND total_attempt_count >= attempt_count
        AND (status <> 'PENDING' OR attempt_count = 0)
        AND (status = 'PENDING' OR attempt_count >= 1)
        AND (status <> 'RETRY_WAIT' OR attempt_count < 5)
    ),
    -- 현재 저장 권한은 PROCESSING에만 존재한다. token과 만료 중 하나만 남을 수 없다.
    CONSTRAINT chk_adn_recipient_claim CHECK (
        (status = 'PROCESSING' AND claim_token IS NOT NULL AND lease_expires_at IS NOT NULL AND lease_expires_at > updated_at)
        OR (status <> 'PROCESSING' AND claim_token IS NULL AND lease_expires_at IS NULL)
    ),
    CONSTRAINT chk_adn_recipient_due CHECK (
        (status IN ('PENDING', 'RETRY_WAIT') AND next_attempt_at IS NOT NULL)
        OR (status NOT IN ('PENDING', 'RETRY_WAIT') AND next_attempt_at IS NULL)
    ),
    CONSTRAINT chk_adn_recipient_delivery CHECK (
        (status = 'DELIVERED' AND notification_id IS NOT NULL AND notification_id > 0
            AND delivered_at IS NOT NULL AND delivered_at <= updated_at)
        OR (status <> 'DELIVERED' AND notification_id IS NULL AND delivered_at IS NULL)
    ),
    -- SQL 원문이나 예외 메시지를 저장할 수 없도록 공개 가능한 실패 분류만 허용한다.
    CONSTRAINT chk_adn_recipient_failure CHECK (
        (status IN ('RETRY_WAIT', 'FAILED') AND failure_code IS NOT NULL
            AND failure_code IN ('DELIVERY_FAILED', 'LEASE_EXPIRED'))
        OR (status NOT IN ('RETRY_WAIT', 'FAILED') AND failure_code IS NULL)
    )
);
CREATE INDEX idx_adn_recipient_due ON admin_notification_recipients(dispatch_id, next_attempt_at, account_id)
    WHERE status IN ('PENDING', 'RETRY_WAIT');
CREATE INDEX idx_adn_recipient_lease ON admin_notification_recipients(dispatch_id, lease_expires_at, account_id)
    WHERE status = 'PROCESSING';
CREATE INDEX idx_adn_recipient_status_page ON admin_notification_recipients(dispatch_id, status, account_id);

-- 재처리 요청의 수락 결과는 불변이다. 같은 키 재조회는 이후 발송 상태와 독립적으로 이 값을 반환한다.
CREATE TABLE admin_notification_retry_requests (
    dispatch_id BIGINT NOT NULL REFERENCES admin_notification_dispatches(id) ON DELETE RESTRICT,
    request_key UUID NOT NULL,
    request_hash TEXT NOT NULL CHECK (request_hash ~ '^[0-9a-f]{64}$'),
    expected_revision BIGINT NOT NULL CHECK (expected_revision > 0),
    accepted_revision BIGINT NOT NULL CHECK (accepted_revision > expected_revision),
    accepted_recipient_count BIGINT NOT NULL CHECK (accepted_recipient_count > 0),
    recovery_round BIGINT NOT NULL CHECK (recovery_round > 0),
    created_principal TEXT NOT NULL CHECK (btrim(created_principal) <> ''),
    created_operator_id BIGINT REFERENCES platform_operators(id) ON DELETE RESTRICT
        CHECK (created_operator_id IS NULL OR created_operator_id > 0),
    created_at TIMESTAMPTZ NOT NULL,
    PRIMARY KEY (dispatch_id, request_key),
    CONSTRAINT chk_adn_retry_dispatch CHECK (dispatch_id > 0)
);

-- 기존 알림 종류의 실제 최신 집합을 보존하고 직접 발송 사건만 추가한다.
ALTER TABLE account_notifications
    DROP CONSTRAINT chk_account_notifications_type,
    ADD CONSTRAINT chk_account_notifications_type CHECK (type IN (
        'COMPANY_MEMBERSHIP_CHANGE_REQUEST_RECEIVED',
        'COMPANY_MEMBERSHIP_REQUEST_RECEIVED',
        'COMPANY_MEMBERSHIP_REQUEST_APPROVED',
        'COMPANY_MEMBERSHIP_REQUEST_REJECTED',
        'COMPANY_MEMBERSHIP_INVITATION_RECEIVED',
        'COMPANY_MERGE_REQUEST_RECEIVED',
        'COMPANY_MERGE_PROPOSAL_RECEIVED',
        'COMPANY_MERGE_REVIEW_OPENED',
        'COMPANY_MERGE_PROPOSAL_DECLINED',
        'COMPANY_MERGE_REJECTED',
        'COMPANY_MERGE_APPEAL_RECEIVED',
        'COMPANY_MERGE_INQUIRY_RECEIVED',
        'COMPANY_MERGE_CLEANUP_STARTED',
        'BID_NOTICE_CORRECTED',
        'BID_NOTICE_REANNOUNCED',
        'BID_NOTICE_RESULT_COMPLETED',
        'BID_NOTICE_DEADLINE_REMINDER',
        'ADMIN_DIRECT_NOTIFICATION'
    ));

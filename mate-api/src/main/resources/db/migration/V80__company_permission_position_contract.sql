-- V79는 배포 중 신·구 binary가 함께 동작할 수 있도록 legacy role/job_title/department를 남겼다.
-- V80부터 position과 leaf permission만 저장 계약이다. 이전 binary는 제거된 column에 쓰므로
-- 이 migration 이후 rollback할 수 없고, DB snapshot 복원 또는 forward-recovery migration이 필요하다.

-- V79 이후 들어온 legacy binary write도 최소 권한을 잃지 않게 insert-only로 수렴시킨다.
-- 이미 직접 부여된 추가 권한은 절대 삭제하거나 덮어쓰지 않는다.
WITH role_permissions(role, permission_code) AS (
    VALUES
        ('VIEWER', 'COMPANY_INFORMATION_VIEW'),
        ('VIEWER', 'COMPANY_MEMBER_LIST_VIEW'),
        ('AGENT', 'COMPANY_INFORMATION_VIEW'),
        ('AGENT', 'COMPANY_MEMBER_LIST_VIEW'),
        ('AGENT', 'COMPANY_INFORMATION_EDIT'),
        ('AGENT', 'COMPANY_INFORMATION_REFRESH_REQUEST'),
        ('AGENT', 'COMPANY_INFORMATION_CHANGE_REVIEW'),
        ('ADMIN', 'COMPANY_INFORMATION_VIEW'),
        ('ADMIN', 'COMPANY_INFORMATION_EDIT'),
        ('ADMIN', 'COMPANY_INFORMATION_REFRESH_REQUEST'),
        ('ADMIN', 'COMPANY_INFORMATION_CHANGE_REVIEW'),
        ('ADMIN', 'COMPANY_VERIFICATION_DOCUMENT_MANAGE'),
        ('ADMIN', 'COMPANY_MEMBER_LIST_VIEW'),
        ('ADMIN', 'COMPANY_MEMBER_INVITE'),
        ('ADMIN', 'COMPANY_MEMBERSHIP_REQUEST_REVIEW'),
        ('ADMIN', 'COMPANY_MEMBER_PROFILE_EDIT'),
        ('ADMIN', 'COMPANY_MEMBER_PERMISSION_MANAGE'),
        ('ADMIN', 'COMPANY_MEMBER_REMOVE'),
        ('ADMIN', 'COMPANY_POSITION_MANAGE'),
        ('ADMIN', 'COMPANY_MERGE_REQUEST'),
        ('ADMIN', 'COMPANY_MERGE_REVIEW'),
        ('ADMIN', 'COMPANY_APPEAL_SUBMIT')
), representative_permissions(permission_code) AS (
    VALUES
        ('COMPANY_INFORMATION_VIEW'),
        ('COMPANY_INFORMATION_EDIT'),
        ('COMPANY_INFORMATION_REFRESH_REQUEST'),
        ('COMPANY_INFORMATION_CHANGE_REVIEW'),
        ('COMPANY_VERIFICATION_DOCUMENT_MANAGE'),
        ('COMPANY_MEMBER_LIST_VIEW'),
        ('COMPANY_MEMBER_INVITE'),
        ('COMPANY_MEMBERSHIP_REQUEST_REVIEW'),
        ('COMPANY_MEMBER_PROFILE_EDIT'),
        ('COMPANY_MEMBER_PERMISSION_MANAGE'),
        ('COMPANY_MEMBER_REMOVE'),
        ('COMPANY_POSITION_MANAGE'),
        ('COMPANY_MERGE_REQUEST'),
        ('COMPANY_MERGE_REVIEW'),
        ('COMPANY_APPEAL_SUBMIT')
), required_permissions AS (
    SELECT membership.id AS membership_id, permission.permission_code
    FROM company_memberships membership
    JOIN role_permissions permission ON permission.role = membership.role

    UNION

    SELECT membership.id AS membership_id, permission.permission_code
    FROM company_memberships membership
    JOIN company_positions position
      ON position.id = membership.position_id
     AND position.company_id = membership.company_id
    CROSS JOIN representative_permissions permission
    WHERE position.type = 'REPRESENTATIVE'
)
INSERT INTO company_membership_permissions (membership_id, permission_code, created_at)
SELECT membership_id, permission_code, CURRENT_TIMESTAMP
FROM required_permissions
ON CONFLICT (membership_id, permission_code) DO NOTHING;

DO $$
BEGIN
    IF EXISTS (
        SELECT 1
        FROM company_memberships membership
        LEFT JOIN company_positions position
          ON position.id = membership.position_id
         AND position.company_id = membership.company_id
        WHERE position.id IS NULL
    ) THEN
        RAISE EXCEPTION 'V80 found a company membership without a company-scoped position';
    END IF;

    IF EXISTS (
        SELECT 1
        FROM company_memberships membership
        CROSS JOIN (
            VALUES
                ('COMPANY_INFORMATION_VIEW'),
                ('COMPANY_MEMBER_LIST_VIEW')
        ) AS required(permission_code)
        WHERE NOT EXISTS (
            SELECT 1
            FROM company_membership_permissions permission
            WHERE permission.membership_id = membership.id
              AND permission.permission_code = required.permission_code
        )
    ) THEN
        RAISE EXCEPTION 'V80 could not converge every company membership to the viewer permission minimum';
    END IF;

    IF EXISTS (
        SELECT 1
        FROM company_memberships membership
        JOIN company_positions position
          ON position.id = membership.position_id
         AND position.company_id = membership.company_id
        CROSS JOIN (
            VALUES
                ('COMPANY_INFORMATION_VIEW'),
                ('COMPANY_INFORMATION_EDIT'),
                ('COMPANY_INFORMATION_REFRESH_REQUEST'),
                ('COMPANY_INFORMATION_CHANGE_REVIEW'),
                ('COMPANY_VERIFICATION_DOCUMENT_MANAGE'),
                ('COMPANY_MEMBER_LIST_VIEW'),
                ('COMPANY_MEMBER_INVITE'),
                ('COMPANY_MEMBERSHIP_REQUEST_REVIEW'),
                ('COMPANY_MEMBER_PROFILE_EDIT'),
                ('COMPANY_MEMBER_PERMISSION_MANAGE'),
                ('COMPANY_MEMBER_REMOVE'),
                ('COMPANY_POSITION_MANAGE'),
                ('COMPANY_MERGE_REQUEST'),
                ('COMPANY_MERGE_REVIEW'),
                ('COMPANY_APPEAL_SUBMIT')
        ) AS required(permission_code)
        WHERE position.type = 'REPRESENTATIVE'
          AND NOT EXISTS (
              SELECT 1
              FROM company_membership_permissions permission
              WHERE permission.membership_id = membership.id
                AND permission.permission_code = required.permission_code
          )
    ) THEN
        RAISE EXCEPTION 'V80 could not converge every representative membership to the full permission set';
    END IF;
END
$$;

DROP INDEX idx_company_memberships_company_status_role;

ALTER TABLE company_memberships
    DROP CONSTRAINT chk_company_memberships_role,
    DROP COLUMN role,
    DROP COLUMN job_title,
    DROP COLUMN department;

CREATE INDEX idx_company_memberships_active_company
    ON company_memberships (company_id, id)
    WHERE status = 'ACTIVE';

CREATE INDEX idx_company_memberships_active_position
    ON company_memberships (company_id, position_id)
    WHERE status = 'ACTIVE';

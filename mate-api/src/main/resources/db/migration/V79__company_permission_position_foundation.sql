-- 기존 소속을 구조화된 직급과 leaf 권한으로 옮길 수 있는지 개인정보 없이 사전 검증한다.
DO $$
BEGIN
    IF EXISTS (
        SELECT 1
        FROM company_memberships
        WHERE role NOT IN ('ADMIN', 'AGENT', 'VIEWER')
    ) THEN
        RAISE EXCEPTION 'V79 cannot map an unknown company membership role';
    END IF;

    IF EXISTS (
        SELECT 1
        FROM company_memberships
        WHERE job_title IS NOT NULL
          AND job_title ~ '[[:cntrl:]]'
    ) THEN
        RAISE EXCEPTION 'V79 cannot map a company position containing control characters';
    END IF;

    IF EXISTS (
        SELECT 1
        FROM company_memberships
        WHERE job_title IS NOT NULL
          AND char_length(btrim(job_title)) > 30
    ) THEN
        RAISE EXCEPTION 'V79 cannot map a company position longer than 30 characters';
    END IF;

    IF EXISTS (
        SELECT 1
        FROM company_memberships
        WHERE btrim(job_title) = '대표자'
          AND role <> 'ADMIN'
    ) THEN
        RAISE EXCEPTION 'V79 cannot map non-ADMIN membership with reserved representative position';
    END IF;
END
$$;

-- 직급 이름은 회사 안에서 공유한다. 대표자는 회사마다 하나인 변경 불가 system position이다.
CREATE TABLE company_positions (
    id BIGSERIAL PRIMARY KEY,
    company_id BIGINT NOT NULL,
    type VARCHAR(20) NOT NULL,
    name VARCHAR(30) NOT NULL,
    version BIGINT NOT NULL DEFAULT 1,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    deleted_at TIMESTAMPTZ,
    CONSTRAINT fk_company_positions_company
        FOREIGN KEY (company_id) REFERENCES companies(id) ON DELETE RESTRICT,
    CONSTRAINT uq_company_positions_id_company UNIQUE (id, company_id),
    CONSTRAINT chk_company_positions_type
        CHECK (type IN ('CUSTOM', 'REPRESENTATIVE')),
    CONSTRAINT chk_company_positions_name
        CHECK (
            name = btrim(name)
            AND name <> ''
            AND char_length(name) <= 30
            AND name !~ '[[:cntrl:]]'
        ),
    CONSTRAINT chk_company_positions_system_lifecycle
        CHECK (
            (
                type = 'REPRESENTATIVE'
                AND name = '대표자'
                AND deleted_at IS NULL
            )
            OR
            (
                type = 'CUSTOM'
                AND name <> '대표자'
            )
        ),
    CONSTRAINT chk_company_positions_version CHECK (version > 0),
    CONSTRAINT chk_company_positions_timestamps
        CHECK (
            updated_at >= created_at
            AND (deleted_at IS NULL OR (deleted_at >= created_at AND updated_at >= deleted_at))
        )
);

CREATE UNIQUE INDEX uq_company_positions_active_name
    ON company_positions(company_id, name)
    WHERE deleted_at IS NULL;

CREATE UNIQUE INDEX uq_company_positions_representative
    ON company_positions(company_id)
    WHERE type = 'REPRESENTATIVE';

CREATE INDEX idx_company_positions_active_selection
    ON company_positions(company_id, type, name, id)
    WHERE deleted_at IS NULL;

INSERT INTO company_positions (company_id, type, name)
SELECT id, 'REPRESENTATIVE', '대표자'
FROM companies;

-- 같은 회사의 같은 legacy 직급은 하나의 custom position으로 합치고 빈 값만 직급 미지정으로 보존한다.
WITH normalized_titles AS (
    SELECT DISTINCT
        company_id,
        CASE
            WHEN job_title IS NULL OR btrim(job_title) = '' THEN '직급 미지정'
            ELSE btrim(job_title)
        END AS position_name
    FROM company_memberships
)
INSERT INTO company_positions (company_id, type, name)
SELECT company_id, 'CUSTOM', position_name
FROM normalized_titles
WHERE position_name <> '대표자';

-- expand 단계에서는 기존 column을 유지하고 새 position과 낙관적 변경 version을 나란히 추가한다.
ALTER TABLE company_memberships
    ADD COLUMN position_id BIGINT,
    ADD COLUMN version BIGINT NOT NULL DEFAULT 1,
    ADD CONSTRAINT chk_company_memberships_version CHECK (version > 0);

UPDATE company_memberships membership
SET position_id = position.id
FROM company_positions position
WHERE position.company_id = membership.company_id
  AND position.deleted_at IS NULL
  AND (
      (
          btrim(membership.job_title) = '대표자'
          AND membership.role = 'ADMIN'
          AND position.type = 'REPRESENTATIVE'
      )
      OR
      (
          NOT (COALESCE(btrim(membership.job_title), '') = '대표자' AND membership.role = 'ADMIN')
          AND position.type = 'CUSTOM'
          AND position.name = CASE
              WHEN membership.job_title IS NULL OR btrim(membership.job_title) = '' THEN '직급 미지정'
              ELSE btrim(membership.job_title)
          END
      )
  );

DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM company_memberships WHERE position_id IS NULL) THEN
        RAISE EXCEPTION 'V79 could not map every company membership to a position';
    END IF;
END
$$;

ALTER TABLE company_memberships
    ALTER COLUMN position_id SET NOT NULL,
    ADD CONSTRAINT fk_company_memberships_position_company
        FOREIGN KEY (position_id, company_id)
        REFERENCES company_positions(id, company_id)
        ON DELETE RESTRICT;

-- 소속별 leaf 권한만 저장하며 active/ended 소속 모두 migration 당시의 최종 집합을 보존한다.
CREATE TABLE company_membership_permissions (
    membership_id BIGINT NOT NULL,
    permission_code VARCHAR(80) NOT NULL,
    created_at TIMESTAMPTZ NOT NULL,
    CONSTRAINT pk_company_membership_permissions PRIMARY KEY (membership_id, permission_code),
    CONSTRAINT fk_company_membership_permissions_membership
        FOREIGN KEY (membership_id) REFERENCES company_memberships(id) ON DELETE RESTRICT,
    CONSTRAINT chk_company_membership_permissions_code CHECK (
        permission_code IN (
            'COMPANY_INFORMATION_VIEW',
            'COMPANY_INFORMATION_EDIT',
            'COMPANY_INFORMATION_REFRESH_REQUEST',
            'COMPANY_INFORMATION_CHANGE_REVIEW',
            'COMPANY_VERIFICATION_DOCUMENT_MANAGE',
            'COMPANY_MEMBER_LIST_VIEW',
            'COMPANY_MEMBER_INVITE',
            'COMPANY_MEMBERSHIP_REQUEST_REVIEW',
            'COMPANY_MEMBER_PROFILE_EDIT',
            'COMPANY_MEMBER_PERMISSION_MANAGE',
            'COMPANY_MEMBER_REMOVE',
            'COMPANY_POSITION_MANAGE',
            'COMPANY_MERGE_REQUEST',
            'COMPANY_MERGE_REVIEW',
            'COMPANY_APPEAL_SUBMIT'
        )
    )
);

CREATE INDEX idx_company_membership_permissions_code
    ON company_membership_permissions(permission_code, membership_id);

INSERT INTO company_membership_permissions (membership_id, permission_code, created_at)
SELECT membership.id, permission.permission_code, CURRENT_TIMESTAMP
FROM company_memberships membership
CROSS JOIN LATERAL unnest(
    CASE membership.role
        WHEN 'VIEWER' THEN ARRAY[
            'COMPANY_INFORMATION_VIEW',
            'COMPANY_MEMBER_LIST_VIEW'
        ]
        WHEN 'AGENT' THEN ARRAY[
            'COMPANY_INFORMATION_VIEW',
            'COMPANY_MEMBER_LIST_VIEW',
            'COMPANY_INFORMATION_EDIT',
            'COMPANY_INFORMATION_REFRESH_REQUEST',
            'COMPANY_INFORMATION_CHANGE_REVIEW'
        ]
        WHEN 'ADMIN' THEN ARRAY[
            'COMPANY_INFORMATION_VIEW',
            'COMPANY_INFORMATION_EDIT',
            'COMPANY_INFORMATION_REFRESH_REQUEST',
            'COMPANY_INFORMATION_CHANGE_REVIEW',
            'COMPANY_VERIFICATION_DOCUMENT_MANAGE',
            'COMPANY_MEMBER_LIST_VIEW',
            'COMPANY_MEMBER_INVITE',
            'COMPANY_MEMBERSHIP_REQUEST_REVIEW',
            'COMPANY_MEMBER_PROFILE_EDIT',
            'COMPANY_MEMBER_PERMISSION_MANAGE',
            'COMPANY_MEMBER_REMOVE',
            'COMPANY_POSITION_MANAGE',
            'COMPANY_MERGE_REQUEST',
            'COMPANY_MERGE_REVIEW',
            'COMPANY_APPEAL_SUBMIT'
        ]
    END
) AS permission(permission_code);

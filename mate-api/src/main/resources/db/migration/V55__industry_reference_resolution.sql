-- 업종명 비교 규칙은 application의 IndustryNameNormalizer와 동일하게 제한한다.
-- 의미 추측 없이 네 separator, ASCII whitespace, ASCII uppercase만 제거·소문자화한다.
ALTER TABLE industries
    ADD COLUMN normalized_name VARCHAR(200)
        GENERATED ALWAYS AS (
            translate(
                name,
                E'ABCDEFGHIJKLMNOPQRSTUVWXYZㆍ·・. \t\n\v\f\r',
                'abcdefghijklmnopqrstuvwxyz'
            )
        ) STORED;

CREATE INDEX idx_industries_active_normalized_name
    ON industries(normalized_name, id)
    WHERE is_active = TRUE AND deleted_at IS NULL;

-- Fresh DB에는 runtime 수집 업종 master가 없으므로 아래 10건을 successor FK용 sparse anchor로만 둔다.
-- 이름은 공식 G2B master artifact의 현재 값이며 다른 metadata는 만들지 않는다.
-- 기존 master row는 ON CONFLICT DO NOTHING으로 절대 덮어쓰지 않고, sparse row는 이후 정상 master upsert가 보강한다.
INSERT INTO industries (code, name, is_active)
VALUES
    ('4989', '지반조성ㆍ포장공사업', TRUE),
    ('4991', '금속창호ㆍ지붕건축물조립공사업', TRUE),
    ('4992', '도장ㆍ습식ㆍ방수ㆍ석공사업', TRUE),
    ('4993', '조경식재ㆍ시설물공사업', TRUE),
    ('4995', '구조물해체ㆍ비계공사업', TRUE),
    ('4998', '철강구조물공사업', TRUE),
    ('4999', '수중ㆍ준설공사업', TRUE),
    ('6201', '승강기ㆍ삭도공사업', TRUE),
    ('6202', '기계설비ㆍ가스공사업', TRUE),
    ('6203', '가스난방공사업', TRUE)
ON CONFLICT (code) DO NOTHING;

-- source 원문을 current 업종으로 해석하는 versioned 공식 reference table이다.
CREATE TABLE industry_reference_mappings (
    id BIGSERIAL PRIMARY KEY,
    legal_regime VARCHAR(40) NOT NULL,
    source_system VARCHAR(30) NOT NULL,
    source_code VARCHAR(20),
    normalized_source_name VARCHAR(200) NOT NULL,
    mapping_kind VARCHAR(30) NOT NULL,
    target_industry_id BIGINT NOT NULL,
    display_subcategory_name VARCHAR(200),
    authority_name VARCHAR(300) NOT NULL,
    authority_url VARCHAR(1000) NOT NULL,
    effective_from DATE NOT NULL,
    mapping_version VARCHAR(50) NOT NULL,
    is_deterministic BOOLEAN NOT NULL DEFAULT TRUE,
    is_active BOOLEAN NOT NULL DEFAULT TRUE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    deleted_at TIMESTAMPTZ,
    CONSTRAINT fk_industry_reference_mappings_target
        FOREIGN KEY (target_industry_id) REFERENCES industries(id) ON DELETE RESTRICT,
    CONSTRAINT chk_industry_reference_mappings_legal_regime
        CHECK (legal_regime IN ('CONSTRUCTION', 'ELECTRICAL', 'INFORMATION_COMMUNICATION', 'FIRE_FACILITY')),
    CONSTRAINT chk_industry_reference_mappings_source_system
        CHECK (source_system IN ('G2B_REPORT', 'G2B_NOTICE', 'COMMON')),
    CONSTRAINT chk_industry_reference_mappings_kind
        CHECK (mapping_kind IN ('NAME_ALIAS', 'OFFICIAL_SUCCESSOR')),
    CONSTRAINT chk_industry_reference_mappings_source_code
        CHECK (source_code IS NULL OR btrim(source_code) <> ''),
    CONSTRAINT chk_industry_reference_mappings_normalized_name
        CHECK (
            btrim(normalized_source_name) <> ''
            AND normalized_source_name = translate(
                normalized_source_name,
                E'ABCDEFGHIJKLMNOPQRSTUVWXYZㆍ·・. \t\n\v\f\r',
                'abcdefghijklmnopqrstuvwxyz'
            )
        ),
    CONSTRAINT chk_industry_reference_mappings_authority
        CHECK (
            btrim(authority_name) <> ''
            AND btrim(authority_url) <> ''
            AND btrim(mapping_version) <> ''
        ),
    CONSTRAINT chk_industry_reference_mappings_shape
        CHECK (
            (mapping_kind = 'NAME_ALIAS' AND display_subcategory_name IS NULL)
            OR
            (
                mapping_kind = 'OFFICIAL_SUCCESSOR'
                AND display_subcategory_name IS NOT NULL
                AND btrim(display_subcategory_name) <> ''
            )
        ),
    CONSTRAINT chk_industry_reference_mappings_lifecycle
        CHECK (
            updated_at >= created_at
            AND (deleted_at IS NULL OR (deleted_at >= created_at AND updated_at >= deleted_at))
        )
);

CREATE UNIQUE INDEX uq_industry_reference_mappings_active_target
    ON industry_reference_mappings(
        legal_regime,
        source_system,
        COALESCE(source_code, ''),
        normalized_source_name,
        mapping_kind,
        target_industry_id
    )
    WHERE is_active = TRUE AND deleted_at IS NULL;

CREATE UNIQUE INDEX uq_industry_reference_mappings_version_relation
    ON industry_reference_mappings(
        mapping_version,
        legal_regime,
        source_system,
        COALESCE(source_code, ''),
        normalized_source_name,
        mapping_kind,
        target_industry_id
    );

CREATE INDEX idx_industry_reference_mappings_active_name
    ON industry_reference_mappings(
        source_system,
        normalized_source_name,
        mapping_kind,
        legal_regime,
        target_industry_id
    )
    WHERE is_active = TRUE AND is_deterministic = TRUE AND deleted_at IS NULL;

CREATE INDEX idx_industry_reference_mappings_active_code
    ON industry_reference_mappings(source_system, source_code, legal_regime, target_industry_id)
    WHERE source_code IS NOT NULL AND is_active = TRUE AND is_deterministic = TRUE AND deleted_at IS NULL;

CREATE INDEX idx_industry_reference_mappings_target
    ON industry_reference_mappings(target_industry_id);

-- 현행 주력분야 대응표가 직접 정한 2022년 전문건설업 통합 관계만 적재한다.
-- authority_url 하나는 복수 법령 근거 전체를 표현하지 못하므로 직접 대응표를 대표 근거로 저장한다.
WITH successor_seed(normalized_source_name, target_code, display_subcategory_name) AS (
    VALUES
        ('토공사업', '4989', '토공사'),
        ('포장공사업', '4989', '포장공사'),
        ('보링그라우팅공사업', '4989', '보링ㆍ그라우팅ㆍ파일공사'),
        ('금속구조물창호온실공사업', '4991', '금속구조물ㆍ창호ㆍ온실공사'),
        ('지붕판금건축물조립공사업', '4991', '지붕판금ㆍ건축물조립공사'),
        ('도장공사업', '4992', '도장공사'),
        ('습식방수공사업', '4992', '습식ㆍ방수공사'),
        ('석공사업', '4992', '석공사'),
        ('조경식재공사업', '4993', '조경식재공사'),
        ('조경시설물설치공사업', '4993', '조경시설물설치공사'),
        ('비계구조물해체공사업', '4995', '구조물해체ㆍ비계공사'),
        ('강구조물공사업', '4998', '철강구조물공사'),
        ('철강재설치공사업', '4998', '철강구조물공사'),
        ('수중공사업', '4999', '수중공사'),
        ('준설공사업', '4999', '준설공사'),
        ('승강기설치공사업', '6201', '승강기설치공사'),
        ('삭도설치공사업', '6201', '삭도설치공사'),
        ('기계설비공사업', '6202', '기계설비공사'),
        ('가스시설시공업(제1종)', '6202', '가스시설공사(제1종)'),
        ('가스시설시공업(제2종)', '6203', '가스시설공사(제2종)'),
        ('가스시설시공업(제3종)', '6203', '가스시설공사(제3종)'),
        ('난방시공업(제1종)', '6203', '난방공사(제1종)'),
        ('난방시공업(제2종)', '6203', '난방공사(제2종)'),
        ('난방시공업(제3종)', '6203', '난방공사(제3종)')
)
INSERT INTO industry_reference_mappings (
    legal_regime,
    source_system,
    source_code,
    normalized_source_name,
    mapping_kind,
    target_industry_id,
    display_subcategory_name,
    authority_name,
    authority_url,
    effective_from,
    mapping_version,
    is_deterministic,
    is_active
)
SELECT
    'CONSTRUCTION',
    'COMMON',
    NULL,
    seed.normalized_source_name,
    'OFFICIAL_SUCCESSOR',
    industry.id,
    seed.display_subcategory_name,
    '건설산업기본법 시행규칙 별표 3(2021.8.31.)',
    'https://law.go.kr/flDownload.do?bylClsCd=110201&flSeq=127714811&gubun=',
    DATE '2022-01-01',
    'CONSTRUCTION_SPECIALTY_2022_V1',
    TRUE,
    TRUE
FROM successor_seed seed
JOIN industries industry ON industry.code = seed.target_code;

-- 이름 표기 차이는 허용하되 target code와 24개 공식 관계의 누락·초과는 migration 자체를 실패시킨다.
DO $$
DECLARE
    active_target_count INTEGER;
    relation_difference_exists BOOLEAN;
BEGIN
    SELECT count(*)
    INTO active_target_count
    FROM industries
    WHERE code IN ('4989', '4991', '4992', '4993', '4995', '4998', '4999', '6201', '6202', '6203')
      AND is_active = TRUE
      AND deleted_at IS NULL;

    IF active_target_count <> 10 THEN
        RAISE EXCEPTION 'V55 requires ten active current-industry target codes, found %', active_target_count;
    END IF;

    SELECT EXISTS (
        WITH expected(normalized_source_name, target_code, display_subcategory_name) AS (
            VALUES
                ('토공사업', '4989', '토공사'),
                ('포장공사업', '4989', '포장공사'),
                ('보링그라우팅공사업', '4989', '보링ㆍ그라우팅ㆍ파일공사'),
                ('금속구조물창호온실공사업', '4991', '금속구조물ㆍ창호ㆍ온실공사'),
                ('지붕판금건축물조립공사업', '4991', '지붕판금ㆍ건축물조립공사'),
                ('도장공사업', '4992', '도장공사'),
                ('습식방수공사업', '4992', '습식ㆍ방수공사'),
                ('석공사업', '4992', '석공사'),
                ('조경식재공사업', '4993', '조경식재공사'),
                ('조경시설물설치공사업', '4993', '조경시설물설치공사'),
                ('비계구조물해체공사업', '4995', '구조물해체ㆍ비계공사'),
                ('강구조물공사업', '4998', '철강구조물공사'),
                ('철강재설치공사업', '4998', '철강구조물공사'),
                ('수중공사업', '4999', '수중공사'),
                ('준설공사업', '4999', '준설공사'),
                ('승강기설치공사업', '6201', '승강기설치공사'),
                ('삭도설치공사업', '6201', '삭도설치공사'),
                ('기계설비공사업', '6202', '기계설비공사'),
                ('가스시설시공업(제1종)', '6202', '가스시설공사(제1종)'),
                ('가스시설시공업(제2종)', '6203', '가스시설공사(제2종)'),
                ('가스시설시공업(제3종)', '6203', '가스시설공사(제3종)'),
                ('난방시공업(제1종)', '6203', '난방공사(제1종)'),
                ('난방시공업(제2종)', '6203', '난방공사(제2종)'),
                ('난방시공업(제3종)', '6203', '난방공사(제3종)')
        ),
        actual AS (
            SELECT mapping.normalized_source_name, industry.code, mapping.display_subcategory_name
            FROM industry_reference_mappings mapping
            JOIN industries industry ON industry.id = mapping.target_industry_id
            WHERE mapping.mapping_version = 'CONSTRUCTION_SPECIALTY_2022_V1'
              AND mapping.mapping_kind = 'OFFICIAL_SUCCESSOR'
              AND mapping.legal_regime = 'CONSTRUCTION'
              AND mapping.source_system = 'COMMON'
              AND mapping.source_code IS NULL
              AND mapping.is_deterministic = TRUE
              AND mapping.is_active = TRUE
              AND mapping.deleted_at IS NULL
        )
        SELECT 1
        FROM (
            (SELECT * FROM expected EXCEPT SELECT * FROM actual)
            UNION ALL
            (SELECT * FROM actual EXCEPT SELECT * FROM expected)
        ) difference
    ) INTO relation_difference_exists;

    IF relation_difference_exists THEN
        RAISE EXCEPTION 'V55 official successor mapping relation set is incomplete or contains extra rows';
    END IF;
END
$$;

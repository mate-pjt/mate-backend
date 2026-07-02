-- 나라장터 업종 및 근거법규서비스 기준 업종 마스터 정보를 기존 industries 테이블에 보강한다.
-- code는 나라장터 indstrytyCd이며, Mate에서 회사 보유 업종과 공고 요구 업종을 매칭할 때 사용하는 기준값이다.
-- 기존 row에는 공식 code가 없을 수 있으므로 nullable로 추가하고, 신규 저장 요청은 application layer에서 blank code를 거절한다.
ALTER TABLE industries
    ALTER COLUMN name TYPE VARCHAR(200),
    ADD COLUMN code VARCHAR(20),
    ADD COLUMN classification_code VARCHAR(20),
    ADD COLUMN classification_name VARCHAR(100),
    ADD COLUMN base_law_name VARCHAR(200),
    ADD COLUMN base_law_article VARCHAR(200),
    ADD COLUMN base_law_url VARCHAR(1000),
    ADD COLUMN related_regulation TEXT,
    ADD COLUMN included_license_text TEXT,
    ADD COLUMN is_active BOOLEAN NOT NULL DEFAULT TRUE,
    ADD COLUMN registered_at TIMESTAMPTZ,
    ADD COLUMN changed_at TIMESTAMPTZ,
    ADD CONSTRAINT uq_industries_code UNIQUE (code),
    ADD CONSTRAINT chk_industries_code_not_blank CHECK (code IS NULL OR btrim(code) <> '');

CREATE INDEX idx_industries_classification_code ON industries(classification_code);
CREATE INDEX idx_industries_is_active ON industries(is_active);

-- Mate 화면에서 업종을 찾기 쉽게 묶기 위한 대분류 기준 테이블이다.
-- 나라장터 공식 업종분류가 아니라 Mate가 정의한 UX용 분류이며, display_mode로 화면 노출 우선순위를 표현한다.
CREATE TABLE industry_categories (
    id BIGSERIAL PRIMARY KEY,
    code VARCHAR(50) NOT NULL,
    name VARCHAR(50) NOT NULL,
    display_mode VARCHAR(30) NOT NULL,
    sort_order INTEGER NOT NULL,
    is_active BOOLEAN NOT NULL DEFAULT TRUE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    deleted_at TIMESTAMPTZ,
    CONSTRAINT uq_industry_categories_code UNIQUE (code),
    CONSTRAINT chk_industry_categories_code_not_blank CHECK (btrim(code) <> ''),
    CONSTRAINT chk_industry_categories_display_mode CHECK (display_mode IN ('VISIBLE', 'SEARCH_ONLY', 'HIDDEN_SEARCH'))
);

-- 업종과 Mate 대분류를 연결하는 테이블이다.
-- 한 업종이 여러 대분류에 노출될 수 있으므로 별도 매핑 테이블로 두며, primary/secondary 개념은 만들지 않는다.
-- 같은 업종-대분류 연결이 중복 저장되지 않도록 unique(industry_id, category_id)로 한 번 더 보장한다.
CREATE TABLE industry_category_mappings (
    id BIGSERIAL PRIMARY KEY,
    industry_id BIGINT NOT NULL,
    category_id BIGINT NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    deleted_at TIMESTAMPTZ,
    CONSTRAINT fk_icm_industry FOREIGN KEY (industry_id) REFERENCES industries(id),
    CONSTRAINT fk_icm_category FOREIGN KEY (category_id) REFERENCES industry_categories(id),
    CONSTRAINT uq_icm_industry_category UNIQUE (industry_id, category_id)
);

CREATE INDEX idx_icm_industry_id ON industry_category_mappings(industry_id);
CREATE INDEX idx_icm_category_id ON industry_category_mappings(category_id);

-- 1차 Mate 업종 대분류 v2 seed다.
-- VISIBLE은 기본 탐색 목록에 노출하고, SEARCH_ONLY는 검색 중심, HIDDEN_SEARCH는 기본 탐색에서 숨기고 검색/검토용으로 사용한다.
INSERT INTO industry_categories (code, name, display_mode, sort_order, is_active)
VALUES
    ('GENERAL_CONSTRUCTION', '종합건설', 'VISIBLE', 1, TRUE),
    ('SPECIALTY_CONSTRUCTION', '전문건설', 'VISIBLE', 2, TRUE),
    ('ELECTRIC_COMM_FIRE', '전기/통신/소방', 'VISIBLE', 3, TRUE),
    ('MECHANICAL_FACILITY', '기계/설비/가스/승강기', 'VISIBLE', 4, TRUE),
    ('DESIGN_SUPERVISION', '설계/감리', 'VISIBLE', 5, TRUE),
    ('ENGINEERING_TECHNICAL', '엔지니어링/기술', 'VISIBLE', 6, TRUE),
    ('ENVIRONMENT_WASTE', '환경/폐기물', 'VISIBLE', 7, TRUE),
    ('SAFETY_INSPECTION_DISASTER', '안전/진단/방재', 'VISIBLE', 8, TRUE),
    ('FOREST_LANDSCAPE_HERITAGE', '산림/조경/문화재', 'VISIBLE', 9, TRUE),
    ('MAINTENANCE_OPERATION', '시설관리/유지보수', 'VISIBLE', 10, TRUE),
    ('IT_SOFTWARE', 'IT/소프트웨어', 'VISIBLE', 11, TRUE),
    ('MANUFACTURING_SUPPLY', '제조/물품/자재', 'SEARCH_ONLY', 12, TRUE),
    ('TRANSPORT_LOGISTICS', '운송/물류', 'SEARCH_ONLY', 13, TRUE),
    ('PROFESSIONAL_SERVICE', '전문서비스/기타용역', 'SEARCH_ONLY', 14, TRUE),
    ('ETC', '기타/검토필요', 'HIDDEN_SEARCH', 99, TRUE);

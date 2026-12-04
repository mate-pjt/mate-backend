-- 화면이 자기 빌드 버전과 비교할 플랫폼별 최신·최소 지원 버전이다. 관리자 API가 플랫폼마다 한 행을 덮어쓴다.
-- 행이 없거나 값이 NULL이면 아직 정하지 않은 것이다. 최소 <= 최신 규칙은 숫자 마디 비교가 필요해 서비스에서 검사한다.
CREATE TABLE app_versions (
    platform VARCHAR PRIMARY KEY CHECK (platform IN ('WEB')),
    latest_version VARCHAR CHECK (latest_version ~ '^[0-9]{1,9}(\.[0-9]{1,9}){0,2}$'),
    minimum_version VARCHAR CHECK (minimum_version ~ '^[0-9]{1,9}(\.[0-9]{1,9}){0,2}$'),
    updated_at TIMESTAMPTZ NOT NULL
);
COMMENT ON COLUMN app_versions.latest_version IS '지금 배포된 가장 최신 버전. 숫자 1~3마디(예: 1.2.0).';
COMMENT ON COLUMN app_versions.minimum_version IS '계속 사용할 수 있는 가장 낮은 버전. 숫자 1~3마디.';

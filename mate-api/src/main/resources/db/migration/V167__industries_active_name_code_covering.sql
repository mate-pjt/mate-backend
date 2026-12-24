-- 활성 업종을 이름과 코드 순으로 읽을 때 검색 결과에 필요한 열을 인덱스에서 함께 가져온다.
CREATE INDEX idx_industries_active_name_code
    ON industries (name, code)
    INCLUDE (id, classification_code, classification_name)
    WHERE is_active AND deleted_at IS NULL;

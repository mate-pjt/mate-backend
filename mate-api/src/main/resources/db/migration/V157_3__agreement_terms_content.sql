-- 이미 게시한 버전의 동의 기록은 유지하고 실제 원문이 등록되기 전에는 빈 상태로 둔다.
ALTER TABLE agreement_terms ADD COLUMN content TEXT;

COMMENT ON COLUMN agreement_terms.content IS '해당 코드·버전의 약관 전문(평문). 미등록은 null';

-- 개찰을 계산할 때 쓴 자료의 버전을 남긴다. 먼저 시작한 수집이 계산한 뒤에 저장되면 자료에 적힌 시각이 이미 본 자료보다 앞서서,
-- 가장 최근에 바뀐 시각만 견주면 빠진 자료가 있는 줄 알 수 없다.
-- 열만 하나 더한다. 이미 계산해 둔 회차는 NULL이라 모두 한 번 다시 계산한다.
ALTER TABLE bid_opening_analyses ADD COLUMN source_version NUMERIC;
COMMENT ON COLUMN bid_opening_analyses.source_version IS '계산에 쓴 개찰 결과, 공고, A값, 기초금액이 저장된 시각을 초로 바꿔 모두 더한 값. 하나라도 새로 저장되면 달라지고, 지금 자료와 다르면 다시 계산한다. 이 값을 남기기 전에 계산했거나 비운 회차는 NULL.';
COMMENT ON COLUMN bid_opening_analyses.source_updated_at IS '계산에 쓴 개찰 결과, 공고, A값, 기초금액 중 가장 최근에 바뀐 시각.';

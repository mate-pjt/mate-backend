-- 입력 정규화가 허용하는 하한율 100을 소수 세 자리 정밀도 그대로 저장할 수 있게 한다.
ALTER TABLE bid_notices
    ALTER COLUMN lower_bound_rate TYPE NUMERIC(6, 3);

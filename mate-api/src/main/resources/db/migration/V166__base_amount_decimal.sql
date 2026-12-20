-- 나라장터는 단가계약 물품·용역의 기초금액(bssamt)을 1578.86, 12.345처럼 소수로 준다.
-- 정수 칸(BIGINT)이라 이런 응답은 저장하지 못하고 실패로 남았으므로, 기초금액 칸만 소수를 담을 수 있게 바꾼다.
--
-- 정밀도를 고정하지 않은 NUMERIC을 쓰는 이유:
-- NUMERIC(p, s)는 읽을 때 모든 값을 소수 s자리로 채워 돌려주므로(예: 150000000 -> 150000000.0000)
-- 기존 정수 기초금액의 응답 모양까지 바뀐다. 정밀도 없는 NUMERIC은 저장한 자릿수 그대로 돌려준다.
-- 대신 소수 자릿수 상한은 아래 검사 제약으로 둔다. 운영에서 실패로 남은 소수 기초금액은 최대 셋째 자리였고,
-- 한 자리 여유를 두어 넷째 자리까지 허용한다. 수집 코드도 넷째 자리를 넘는 값은 반올림 없이 실패로 남긴다.
--
-- BIGINT -> NUMERIC 변환은 값 손실이 없다. 다른 금액 칸은 정수로만 오므로 그대로 둔다.
-- 타입 변경은 표를 다시 쓰므로, 한 문장으로 묶어 재작성 한 번에 새 제약 검사까지 끝낸다.
ALTER TABLE bid_notice_base_amounts
    ALTER COLUMN base_amount TYPE NUMERIC USING base_amount::NUMERIC,
    ADD CONSTRAINT chk_bn_base_amount_scale
        CHECK (scale(base_amount) <= 4);

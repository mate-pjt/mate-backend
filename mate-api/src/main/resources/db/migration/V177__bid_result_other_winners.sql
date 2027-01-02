-- 물품 공고는 한 분류에 낙찰자가 여러 곳일 수 있다. 대표 낙찰자는 bid_notice_results에 그대로 두고, 나머지 업체만 담는다.
CREATE TABLE bid_notice_result_other_winners (
    id BIGSERIAL PRIMARY KEY,
    bid_result_id BIGINT NOT NULL,
    -- 대표 낙찰자 다음부터의 순서다. 낙찰금액이 낮은 순서로 1부터 매긴다.
    winner_order INTEGER NOT NULL,
    winner_name VARCHAR(500) NOT NULL,
    winner_business_no VARCHAR(20) NOT NULL,
    winner_ceo_name VARCHAR(200),
    winner_address VARCHAR(1000),
    winner_phone VARCHAR(100),
    successful_bid_amount NUMERIC(24, 2),
    successful_bid_rate NUMERIC(18, 8),
    successful_bid_date DATE,
    created_at TIMESTAMPTZ NOT NULL,
    CONSTRAINT fk_bn_result_other_winner_result FOREIGN KEY (bid_result_id) REFERENCES bid_notice_results(id),
    CONSTRAINT uq_bn_result_other_winner_order UNIQUE (bid_result_id, winner_order),
    CONSTRAINT chk_bn_result_other_winner_order CHECK (winner_order > 0),
    CONSTRAINT chk_bn_result_other_winner_amount CHECK (successful_bid_amount IS NULL OR successful_bid_amount >= 0)
);

-- 회사가 선택한 희망 입찰공고 금액대를 저장한다. NULL은 rollout 이전 또는 아직 설정하지 않은 상태다.
ALTER TABLE companies
    ADD COLUMN preferred_bid_notice_amount_range VARCHAR(50),
    ADD CONSTRAINT chk_companies_preferred_bid_notice_amount_range
        CHECK (
            preferred_bid_notice_amount_range IS NULL
            OR preferred_bid_notice_amount_range IN (
                'BELOW_100_MILLION',
                'FROM_100_MILLION_TO_500_MILLION',
                'FROM_500_MILLION_TO_1_BILLION',
                'FROM_1_BILLION_TO_5_BILLION',
                'AT_LEAST_5_BILLION',
                'ANY'
            )
        );

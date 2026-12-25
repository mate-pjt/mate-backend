-- 목록 필터가 공고 본문이나 참여 업체가 든 큰 표를 읽지 않고 조건을 판단하도록, 필터에 쓰는 열을 인덱스에 담는다.

-- 결과 검색은 결과마다 개찰 1순위 업체 이름을 확인한다. 참여 업체 480만 행 중 1순위만 담는다.
-- 조건은 PublicBidNoticeLatestResultRowSource.firstPlace와 글자까지 같아야 쓰인다.
CREATE INDEX idx_bn_result_participants_first_place
    ON bid_notice_result_participants (bid_result_id, source_row_order, id)
    INCLUDE (participant_name, bid_rate)
    WHERE deleted_at IS NULL AND opening_rank = '1';

-- 업종·지역으로 찾은 뒤 어느 공고인지 알려고 표를 다시 읽지 않게 한다. 앞 열이 같은 기존 인덱스를 대신한다.
CREATE INDEX idx_bn_license_current_code_notice
    ON bid_notice_license_limit_current_industries (industry_code, bid_notice_id)
    WHERE industry_code IS NOT NULL;
DROP INDEX idx_bn_license_current_code;

CREATE INDEX idx_bn_region_current_region_notice
    ON bid_notice_participation_region_current_items (region_id, bid_notice_id)
    WHERE region_id IS NOT NULL;
DROP INDEX idx_bn_region_current_region;

-- 진행 중인 공고를 검색어·계약방법·금액·공동수급·날짜로 거르고 정렬할 때 쓴다.
-- 필터가 없는 기본 목록은 크기가 1/3인 idx_bid_notices_upcoming_or_open만 읽는 편이 빨라 그대로 함께 둔다.
CREATE INDEX idx_bid_notices_upcoming_or_open_filter
    ON bid_notices (greatest(bid_begin_date, coalesce(bid_end_date, open_date, 'infinity'::timestamptz)))
    INCLUDE (
        id, bid_type, bid_ntce_no, bid_ntce_ord, bid_begin_date, bid_end_date, open_date, status,
        contract_method, estimated_price, joint_supply_method_code, regional_mandatory_joint_contract_rule,
        bid_qualification_registration_deadline_at, notice_published_at,
        notice_name, order_agency_name, demand_agency_name
    )
    WHERE deleted_at IS NULL;

-- 결과 목록의 계약방법·금액·공동수급 필터에 쓰는 열을 V169의 인덱스에 더한다.
DROP INDEX idx_bid_notices_result_candidate;
CREATE INDEX idx_bid_notices_result_candidate
    ON bid_notices (id)
    INCLUDE (
        bid_type, open_date,
        contract_method, estimated_price, joint_supply_method_code, regional_mandatory_joint_contract_rule
    )
    WHERE deleted_at IS NULL;

-- 새로 들어온 행이 정리되기 전에는 인덱스만으로 읽지 못하고 표를 다시 읽는다.
-- 기본값은 전체의 20%가 새로 들어와야 정리해, 목록에 가장 많이 나오는 최근 공고와 결과가 계속 느리다.
ALTER TABLE bid_notice_result_participants SET (autovacuum_vacuum_insert_scale_factor = 0.02);
ALTER TABLE bid_notice_license_limit_publications SET (autovacuum_vacuum_insert_scale_factor = 0.02);
ALTER TABLE bid_notice_license_limit_current_industries SET (autovacuum_vacuum_insert_scale_factor = 0.02);
ALTER TABLE bid_notice_participation_region_publications SET (autovacuum_vacuum_insert_scale_factor = 0.02);
ALTER TABLE bid_notice_participation_region_current_items SET (autovacuum_vacuum_insert_scale_factor = 0.02);
ALTER TABLE bid_notice_user_publications SET (autovacuum_vacuum_insert_scale_factor = 0.02);

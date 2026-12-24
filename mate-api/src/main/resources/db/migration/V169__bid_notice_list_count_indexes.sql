-- 목록의 전체 건수를 셀 때 공고 본문이 든 큰 표를 읽지 않도록, 건수에 필요한 열만 담은 작은 인덱스를 둔다.

-- 시작 전이거나 마감되지 않은 공고를 한 번의 범위로 찾는다. 식은 BidNoticeProgressConditionFactory.upcomingOrOpen과 같아야 쓰인다.
CREATE INDEX idx_bid_notices_upcoming_or_open
    ON bid_notices (greatest(bid_begin_date, coalesce(bid_end_date, open_date, 'infinity'::timestamptz)))
    INCLUDE (id, bid_type, bid_ntce_no, bid_ntce_ord, bid_begin_date, bid_end_date, open_date, status)
    WHERE deleted_at IS NULL;

-- 부분 인덱스의 식에는 통계가 쓰이지 않는다. 없으면 PostgreSQL이 대상을 전체의 1/3로 잡아 표 전체 읽기를 고른다.
CREATE STATISTICS st_bid_notices_upcoming_or_open
    ON (greatest(bid_begin_date, coalesce(bid_end_date, open_date, 'infinity'::timestamptz)))
    FROM bid_notices;

-- 첫 차수(000)는 어떤 차수도 대신하지 못한다. 대신할 수 있는 차수만 담아 새 차수가 있는지 확인한다.
CREATE INDEX idx_bid_notices_later_round
    ON bid_notices (bid_ntce_no)
    INCLUDE (bid_ntce_ord, status, id)
    WHERE deleted_at IS NULL AND bid_ntce_ord <> '000';

-- 결과가 발표된 공고인지 확인한다. 상태 목록은 BidNoticeProgressConditionFactory.RESULT_AVAILABLE_STATUS_NAMES와 같아야 쓰인다.
CREATE INDEX idx_bn_result_available_notice
    ON bid_notice_results (bid_notice_id)
    WHERE deleted_at IS NULL
        AND result_status IN ('OPENED', 'AWARD_PENDING', 'AWARDED', 'UNSUCCESSFUL', 'REBID');

-- 결과 목록은 공고의 유형과 개찰일만 있으면 후보와 건수를 정할 수 있다.
CREATE INDEX idx_bid_notices_result_candidate
    ON bid_notices (id)
    INCLUDE (bid_type, open_date)
    WHERE deleted_at IS NULL;

-- 인덱스만 읽으려면 표가 자주 정리돼 있어야 한다. 기본값은 전체의 20%가 바뀌어야 정리해 며칠씩 걸린다.
ALTER TABLE bid_notices SET (autovacuum_vacuum_scale_factor = 0.02);
ALTER TABLE bid_notice_results SET (autovacuum_vacuum_scale_factor = 0.02);

-- 위 통계를 바로 채운다. 표 전체를 분석하면 1분 넘게 걸려 배포 중 서버가 그만큼 늦게 뜨므로 열 하나만 고른다.
-- 식 통계는 고른 열과 상관없이 함께 만들어진다.
ANALYZE bid_notices (bid_begin_date);

ALTER TABLE bid_notices
    ADD COLUMN notice_agency_officer_name VARCHAR(35),
    ADD COLUMN notice_agency_officer_phone VARCHAR(25),
    ADD COLUMN notice_agency_officer_email VARCHAR(100),
    ADD COLUMN demand_agency_officer_email VARCHAR(100);

COMMENT ON COLUMN bid_notices.notice_agency_officer_name IS
    '나라장터 입찰공고 응답의 공고기관 담당자명(ntceInsttOfclNm).';
COMMENT ON COLUMN bid_notices.notice_agency_officer_phone IS
    '나라장터 입찰공고 응답의 공고기관 담당자전화번호(ntceInsttOfclTelNo).';
COMMENT ON COLUMN bid_notices.notice_agency_officer_email IS
    '나라장터 입찰공고 응답의 공고기관 담당자이메일(ntceInsttOfclEmailAdrs).';
COMMENT ON COLUMN bid_notices.demand_agency_officer_email IS
    '나라장터 입찰공고 응답의 수요기관 담당자이메일(dminsttOfclEmailAdrs).';

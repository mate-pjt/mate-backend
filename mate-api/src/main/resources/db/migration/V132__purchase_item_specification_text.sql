-- 정규화된 구매품목 규격을 길이 제한으로 잃지 않도록 중간·최종 저장 열을 함께 확장한다.
ALTER TABLE bid_notice_purchase_item_staging_rows
    ALTER COLUMN specification TYPE TEXT;

ALTER TABLE bid_notice_purchase_items
    ALTER COLUMN specification TYPE TEXT;

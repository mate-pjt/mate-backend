-- 활성 구매품목의 세부품명번호 exact lookup이 전체 품목 projection을 훑지 않게 한다.
CREATE INDEX idx_bn_purchase_item_detailed_related
    ON bid_notice_purchase_items(detailed_item_no, bid_notice_id, bid_clsfc_no)
    WHERE deleted_at IS NULL AND detailed_item_no IS NOT NULL;

-- 세부품명번호가 없는 source의 물품분류번호 fallback도 같은 target identity 컬럼을 함께 제공한다.
CREATE INDEX idx_bn_purchase_item_classification_related
    ON bid_notice_purchase_items(item_classification_no, bid_notice_id, bid_clsfc_no)
    WHERE deleted_at IS NULL AND item_classification_no IS NOT NULL;

-- 임시 사진을 지우지 못했거나 같은 사진을 동시에 확정해도 계정 사진은 한 번만 바뀐다.
CREATE TABLE account_profile_photo_uploads_used (
    upload_id UUID PRIMARY KEY
);
COMMENT ON TABLE account_profile_photo_uploads_used IS '사진 변경과 같은 트랜잭션에서 기록하는 사용 완료 번호. 계정 번호와 사진 정보는 저장하지 않는다.';
COMMENT ON COLUMN account_profile_photo_uploads_used.upload_id IS '서버가 임의로 발급한 일회용 업로드 번호. 사진을 다시 교체해도 이전 번호는 재사용할 수 없다.';

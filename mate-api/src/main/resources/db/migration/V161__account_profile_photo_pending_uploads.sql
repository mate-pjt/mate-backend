-- 확정한 번호는 사진 교체와 동시에 지운다. 만료된 번호는 즉시 효력을 잃고 다음 발급에서 정리한다.
CREATE TABLE account_profile_photo_pending_uploads (
    upload_id UUID PRIMARY KEY,
    expires_at TIMESTAMPTZ NOT NULL
);
COMMENT ON TABLE account_profile_photo_pending_uploads IS '계정 사진 교체를 기다리는 업로드 번호. 계정 번호와 파일 내용은 보관하지 않는다.';
COMMENT ON COLUMN account_profile_photo_pending_uploads.upload_id IS '서버가 임의로 발급한 일회용 사진 업로드 번호.';
COMMENT ON COLUMN account_profile_photo_pending_uploads.expires_at IS '업로드 주소와 같은 만료 시각. 이 시각부터 사진을 확정할 수 없다.';
CREATE INDEX idx_account_profile_photo_pending_expiry ON account_profile_photo_pending_uploads (expires_at);

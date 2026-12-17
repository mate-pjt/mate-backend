-- 신규 탈퇴 요청만 삭제 대상으로 등록한다. 기존 회원의 상태와 파일은 변경하지 않는다.
ALTER TABLE accounts ADD COLUMN profile_photo_cleanup_at TIMESTAMPTZ;
COMMENT ON COLUMN accounts.profile_photo_cleanup_at IS '탈퇴 후 개인 사진을 다음에 삭제하거나 재확인할 시각. NULL이면 예약 없음';
CREATE INDEX idx_accounts_profile_photo_cleanup ON accounts (profile_photo_cleanup_at, id)
    WHERE profile_photo_cleanup_at IS NOT NULL;

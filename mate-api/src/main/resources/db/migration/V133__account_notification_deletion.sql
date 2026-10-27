-- 행을 보존해 사건 중복 제거 key와 관리자 발송 수신 이력의 FK를 유지한다.
ALTER TABLE account_notifications ADD COLUMN deleted_at TIMESTAMPTZ;
COMMENT ON COLUMN account_notifications.deleted_at IS '받은 알림을 숨긴 최초 서버 시각. NULL이면 삭제되지 않은 알림';

CREATE INDEX idx_account_notifications_visible_created
    ON account_notifications(account_id, created_at DESC, id DESC)
    WHERE deleted_at IS NULL;
CREATE INDEX idx_account_notifications_visible_unread
    ON account_notifications(account_id, created_at DESC, id DESC)
    WHERE deleted_at IS NULL AND read_at IS NULL;

-- 기존 INSERT/최초 읽음 신호를 유지하며 최초 삭제 전이를 추가한다.
-- NOTIFY는 commit 후 전달되므로 rollback은 사용자에게 변경을 알리지 않는다.
CREATE OR REPLACE FUNCTION notify_account_notification_changed()
RETURNS TRIGGER
LANGUAGE plpgsql
AS $$
BEGIN
    IF TG_OP = 'INSERT' THEN
        PERFORM pg_notify('mate_account_notification_changed', NEW.account_id::text);
    ELSIF (OLD.deleted_at IS NULL AND NEW.deleted_at IS NOT NULL)
       OR (OLD.read_at IS NULL AND NEW.read_at IS NOT NULL AND NEW.deleted_at IS NULL) THEN
        PERFORM pg_notify('mate_account_notification_changed', NEW.account_id::text);
    END IF;
    RETURN NEW;
END;
$$;

DROP TRIGGER trg_account_notifications_realtime_signal ON account_notifications;
CREATE TRIGGER trg_account_notifications_realtime_signal
AFTER INSERT OR UPDATE OF read_at, deleted_at ON account_notifications
FOR EACH ROW EXECUTE FUNCTION notify_account_notification_changed();

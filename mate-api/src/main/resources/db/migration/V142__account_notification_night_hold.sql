-- 야간 수신 미동의 계정의 야간 알림을 다음 09:00(KST)까지 목록·미확인 수에서 숨기기 위한 공개 시각이다.
-- 보류하지 않는 알림과 보류가 풀린 알림은 created_at과 같다. available_at > created_at인 행만 아직 공개 신호를 받지 못한 보류 행이다.
ALTER TABLE account_notifications ADD COLUMN available_at TIMESTAMPTZ;
UPDATE account_notifications SET available_at = created_at;
ALTER TABLE account_notifications ALTER COLUMN available_at SET NOT NULL;
COMMENT ON COLUMN account_notifications.available_at IS
    '사용자에게 보이기 시작하는 시각. 보류 중이면 다음 09:00 KST, 보류가 없거나 풀리면 created_at';

-- 값을 지정하지 않은 저장 경로(마감 알림 등)는 보류 없이 생성 즉시 공개한다.
CREATE OR REPLACE FUNCTION default_account_notification_available_at()
RETURNS TRIGGER
LANGUAGE plpgsql
AS $$
BEGIN
    NEW.available_at := COALESCE(NEW.available_at, NEW.created_at);
    RETURN NEW;
END;
$$;

CREATE TRIGGER trg_account_notifications_default_available_at
BEFORE INSERT ON account_notifications
FOR EACH ROW EXECUTE FUNCTION default_account_notification_available_at();

-- 공개 시각이 지난 보류 행을 주기적으로 찾기 위한 작은 부분 index다. 보류가 풀린 행은 index에서 빠진다.
CREATE INDEX idx_account_notifications_held_available
    ON account_notifications(available_at)
    WHERE available_at > created_at;

-- 보류 행 INSERT는 아직 보이지 않으므로 신호를 보내지 않는다.
-- 보류 해제(available_at을 created_at으로 되돌림)는 그 계정에 새 알림이 보이게 된 사건이므로 신호를 보낸다.
-- 기존 INSERT·최초 읽음·최초 삭제 신호는 그대로 유지한다. NOTIFY는 commit 후 전달되고 같은 transaction의 같은 계정 신호는 하나로 합쳐진다.
CREATE OR REPLACE FUNCTION notify_account_notification_changed()
RETURNS TRIGGER
LANGUAGE plpgsql
AS $$
BEGIN
    IF TG_OP = 'INSERT' THEN
        IF NEW.available_at <= NEW.created_at THEN
            PERFORM pg_notify('mate_account_notification_changed', NEW.account_id::text);
        END IF;
    ELSIF (OLD.deleted_at IS NULL AND NEW.deleted_at IS NOT NULL)
       OR (OLD.read_at IS NULL AND NEW.read_at IS NOT NULL AND NEW.deleted_at IS NULL)
       OR (NEW.available_at < OLD.available_at AND NEW.available_at <= NEW.created_at AND NEW.deleted_at IS NULL) THEN
        PERFORM pg_notify('mate_account_notification_changed', NEW.account_id::text);
    END IF;
    RETURN NEW;
END;
$$;

DROP TRIGGER trg_account_notifications_realtime_signal ON account_notifications;
CREATE TRIGGER trg_account_notifications_realtime_signal
AFTER INSERT OR UPDATE OF read_at, deleted_at, available_at ON account_notifications
FOR EACH ROW EXECUTE FUNCTION notify_account_notification_changed();

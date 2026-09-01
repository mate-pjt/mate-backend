-- 행이 실제 INSERT되거나 read_at이 최초 null→non-null 전이된 뒤 계정 식별자만 알린다. PostgreSQL은 commit 뒤 NOTIFY를 전달하므로
-- rollback된 변경은 노출되지 않고, 충돌로 INSERT되지 않은 행은 AFTER trigger 자체를 실행하지 않는다.
CREATE OR REPLACE FUNCTION notify_account_notification_changed()
RETURNS TRIGGER
LANGUAGE plpgsql
AS $$
BEGIN
    IF TG_OP = 'INSERT' THEN
        PERFORM pg_notify('mate_account_notification_changed', NEW.account_id::text);
    ELSIF OLD.read_at IS NULL AND NEW.read_at IS NOT NULL THEN
        -- 최초 읽음 전이만 알리고 읽음 시각 정정·해제·같은 값 재기록은 새 사용자 사건으로 해석하지 않는다.
        PERFORM pg_notify('mate_account_notification_changed', NEW.account_id::text);
    END IF;

    RETURN NEW;
END;
$$;

CREATE TRIGGER trg_account_notifications_realtime_signal
AFTER INSERT OR UPDATE OF read_at ON account_notifications
FOR EACH ROW
EXECUTE FUNCTION notify_account_notification_changed();

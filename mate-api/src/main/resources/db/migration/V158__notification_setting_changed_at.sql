-- 기존 행의 공용 updated_at으로는 어느 항목이 바뀌었는지 알 수 없다. 기록이 없는 항목은 NULL로 둔다.
ALTER TABLE account_notification_settings
    ADD COLUMN detail_alerts_changed_at TIMESTAMPTZ,
    ADD COLUMN night_alerts_changed_at TIMESTAMPTZ;

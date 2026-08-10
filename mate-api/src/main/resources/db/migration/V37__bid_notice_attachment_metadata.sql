DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM bid_notice_attachments) THEN
        RAISE EXCEPTION 'bid_notice_attachments contains rows; MAT-63 does not define a legacy attachment backfill';
    END IF;
END
$$;

ALTER TABLE bid_notice_attachments
    ADD COLUMN file_order SMALLINT NOT NULL,
    ALTER COLUMN file_name TYPE VARCHAR(400);

ALTER TABLE bid_notice_attachments
    ADD CONSTRAINT chk_bn_attachment_file_order
        CHECK (file_order BETWEEN 1 AND 10);

CREATE UNIQUE INDEX uq_bn_attachment_active_order
    ON bid_notice_attachments (bid_notice_id, file_order)
    WHERE deleted_at IS NULL;

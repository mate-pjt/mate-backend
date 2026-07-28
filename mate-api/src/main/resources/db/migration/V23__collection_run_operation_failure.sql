-- 수집 실행 실패가 후속 작업을 terminal 상태로 닫을 수 있도록 중단 상태와 안전한 오류 코드를 추가한다.
ALTER TABLE nara_collection_run_operations
    ADD COLUMN error_code VARCHAR(100);

-- 기존 FAILED 행은 새 오류 계약을 통과할 수 있는 안전한 코드와 요약으로 보완한다.
UPDATE nara_collection_run_operations
SET error_code = 'LEGACY_OPERATION_FAILURE',
    error_message = COALESCE(NULLIF(btrim(error_message), ''), '기존 수집 작업 실패')
WHERE status = 'FAILED';

DO
$$
BEGIN
    IF EXISTS (
        SELECT 1
        FROM nara_collection_run_operations
        WHERE status IN ('PENDING', 'RUNNING', 'COMPLETED')
          AND error_message IS NOT NULL
    ) THEN
        RAISE EXCEPTION '완료 또는 진행 상태의 수집 작업에 오류 메시지가 존재합니다.';
    END IF;
END
$$;

ALTER TABLE nara_collection_run_operations
    DROP CONSTRAINT chk_nara_collection_run_operations_status,
    ADD CONSTRAINT chk_nara_collection_run_operations_status
        CHECK (
            status IN (
                'PENDING',
                'RUNNING',
                'COMPLETED',
                'PARTIALLY_FAILED',
                'FAILED',
                'SKIPPED',
                'ABORTED'
            )
        ),
    ADD CONSTRAINT chk_nara_collection_run_operations_failure_error
        CHECK (
            (
                status = 'FAILED'
                AND error_code IS NOT NULL
                AND btrim(error_code) <> ''
                AND error_message IS NOT NULL
                AND btrim(error_message) <> ''
            )
            OR
            (
                status = 'PARTIALLY_FAILED'
                AND error_code IS NULL
            )
            OR
            (
                status IN ('PENDING', 'RUNNING', 'COMPLETED', 'SKIPPED', 'ABORTED')
                AND error_code IS NULL
                AND error_message IS NULL
            )
        );

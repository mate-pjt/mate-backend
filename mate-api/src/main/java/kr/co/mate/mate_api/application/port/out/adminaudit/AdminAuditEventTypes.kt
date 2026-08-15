package kr.co.mate.mate_api.application.port.out.adminaudit

enum class AdminAuditAction {
    RECOLLECT_PURCHASE_ITEMS,
    RECOLLECT_BASE_AMOUNT,
    RECOLLECT_A_VALUE,
}

enum class AdminAuditTargetType {
    BID_NOTICE,
}

enum class AdminAuditResult {
    ACCEPTED,
    COMPLETED,
    FAILED,
}

enum class AdminAuditFailureReason {
    AIRFLOW_TRIGGER_REJECTED,
    EXTERNAL_CALL_FAILED,
    COLLECTION_RESULT_FAILED,
    CALLBACK_REPORTED_FAILURE,
    SOURCE_JOB_TERMINAL_FAILED,
    STALE_SOURCE_JOB_FAILED,
}

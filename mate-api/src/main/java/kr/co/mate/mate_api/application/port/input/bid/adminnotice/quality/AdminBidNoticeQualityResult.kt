package kr.co.mate.mate_api.application.port.input.bid.adminnotice.quality

data class AdminBidNoticeQualityResult(
    val bidNoticeId: Long,
    val status: AdminBidNoticeDataQualityStatus,
    val issueCount: Int,
    val issues: List<AdminBidNoticeQualityIssue>,
    val revision: String,
)

data class AdminBidNoticeQualityIssue(
    val code: AdminBidNoticeQualityIssueCode,
    val label: String,
    val description: String,
    val severity: AdminBidNoticeQualitySeverity,
)

enum class AdminBidNoticeDataQualityStatus {
    COLLECTION_FAILED,
    ACTION_REQUIRED,
    INCOMPLETE,
    HEALTHY,
}

enum class AdminBidNoticeQualitySeverity {
    ERROR,
    WARNING,
    INFO,
}

enum class AdminBidNoticeQualityIssueCode {
    SOURCE_JOB_FAILED,
    SOURCE_JOB_PARTIALLY_PROCESSED,
    PARTICIPATION_REGION_FETCH_FAILED,
    PARTICIPATION_REGION_PENDING,
    LICENSE_LIMIT_FETCH_FAILED,
    LICENSE_LIMIT_PENDING,
    REGION_MAPPING_REVIEW_REQUIRED,
    A_VALUE_RECONCILIATION_REQUIRED,
    NOTICE_PUBLISHED_AT_MISSING,
    CONTRACT_METHOD_MISSING,
    COLLECTION_RUN_ATTENTION_REQUIRED,
}
